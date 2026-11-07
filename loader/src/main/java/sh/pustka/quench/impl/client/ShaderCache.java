package sh.pustka.quench.impl.client;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.device.DeviceInfo;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.ShaderSource;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import com.mojang.renderpearl.backend.api.BackendRenderPipeline;
import com.mojang.renderpearl.frontend.shaders.SPIRVModule;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceArrayMap;
import it.unimi.dsi.fastutil.objects.ReferenceArrayList;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderDefines;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.Util;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.impl.Mods;

/**
 * Quench's shader cache. Minecraft 26.3 compiles each render pipeline's GLSL to SPIR-V with
 * shaderc, reflects on the SPIR-V to bind its vertex attributes and uniforms and, for the OpenGL
 * backend, turns it back into GLSL with SPIRV-Cross for the driver to compile. That takes about a
 * second of CPU, on the loading threads, and gives the same answer every launch until a resource
 * pack, a mod, the game or the graphics device changes, so Quench keeps what it gives in
 * {@code .quench/cache/shaders} in the game folder: each pipeline's SPIR-V, its attribute and
 * uniform bindings, and its GLSL.
 *
 * <p>On a warm launch a pipeline's create info is made from the cache instead of compiled, and the
 * OpenGL backend gets the cached GLSL instead of decompiling it. The driver still compiles and
 * links each program, as before. The SPIR-V is kept too, so the Vulkan backend can use the cache.
 * Each entry carries a fingerprint of its pipeline's definition and stage sources, so a pipeline
 * that changed is compiled afresh. {@code -Dquench.shaderCache.verify=true} also compiles every
 * pipeline vanilla's way and compares. {@code -Dquench.shaderCache=false} turns the cache off.
 *
 * <p>Only pipelines compiled from a resource reload's own shader sources use the cache. The few
 * the loading screen compiles before the first reload, and post effects compiled later on, are
 * compiled as usual.
 */
public final class ShaderCache {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    private static final boolean VERIFY = Boolean.getBoolean("quench.shaderCache.verify");
    /** Entries kept: the current one and the one before, as for the other caches. */
    private static final int KEEP = 2;
    private static final String PREFIX = "shaders-";
    private static final String SUFFIX = ".shaders";
    /** The current resource reload's use of the cache. */
    private static volatile Session session;

    private ShaderCache() {
    }

    /**
     * Called at the start of the patched {@code ShaderManager.loadConfigs}, which starts each
     * reload's shader loading: starts reading what's cached while the sources load.
     */
    public static void loadingConfigs(ResourceManager resources) {
        session = new Session(CompletableFuture.supplyAsync(() -> open(resources), Util.backgroundExecutor()));
    }

    /** Called with what the patched {@code ShaderManager.loadConfigs} returns: the shader sources this reload compiles from. */
    public static void loadedConfigs(ShaderSource configs) {
        Session current = session;
        if (current != null) {
            current.configs = configs;
        }
    }

    /**
     * Called at the start of the patched {@code PipelineBuilder.generateBackendCreateInfo}, which
     * compiles a pipeline's shaders to SPIR-V and works out its bindings.
     *
     * @return the create info made from the cache, or null to let vanilla compile the pipeline
     */
    public static BackendRenderPipeline.CreateInfo createInfo(RenderPipeline pipeline, ShaderSource source,
                                                              ReferenceArrayList<BackendRenderPipeline.CreateInfo.Shader> shaders,
                                                              Object2IntOpenHashMap<String> uniformBindings) {
        Session current = active(source);
        if (current == null || VERIFY) {
            return null;
        }
        ShaderCacheFile.Pipeline cached = current.cached(pipeline, source);
        BackendRenderPipeline.CreateInfo created = cached == null ? null : build(cached, pipeline, shaders, uniformBindings);
        if (created != null) {
            current.tracked.put(created, new Tracked(cached, true, null));
            current.pipelines.put(cached.location(), cached);
            current.hits.incrementAndGet();
        }
        return created;
    }

    /** Called with what the patched {@code generateBackendCreateInfo} returns, as it returns. */
    public static BackendRenderPipeline.CreateInfo created(BackendRenderPipeline.CreateInfo created, RenderPipeline pipeline, ShaderSource source,
                                                           Object2IntOpenHashMap<String> uniformBindings) {
        Session current = active(source);
        if (created == null || current == null) {
            return created;
        }
        ShaderCacheFile.Pipeline fresh;
        try {
            fresh = record(created, pipeline, source);
        } catch (RuntimeException e) {
            LOGGER.debug("Not caching the shaders of {}", pipeline.getLocation(), e);
            return created;
        }
        ShaderCacheFile.Pipeline cached = VERIFY ? current.cached(pipeline, source) : null;
        if (cached != null) {
            current.pipelineChecks.result(cached.sameAs(fresh), fresh.location());
        } else {
            current.misses.incrementAndGet();
            current.dirty = true;
        }
        current.tracked.put(created, new Tracked(fresh, false, cached));
        current.pipelines.put(fresh.location(), fresh);
        return created;
    }

    /**
     * Called at the start of the patched {@code GlPipelineRecompiler.decompileShaders}, which turns
     * a pipeline's SPIR-V back into GLSL for OpenGL.
     *
     * @return the cached GLSL by shader, or null to let vanilla decompile them
     */
    public static Map<BackendRenderPipeline.CreateInfo.Shader, String> decompiled(BackendRenderPipeline.CreateInfo createInfo) {
        Session current = session;
        Tracked tracked = current == null || VERIFY ? null : current.tracked.get(createInfo);
        if (tracked == null || !tracked.fromCache() || tracked.entry().glsl() == null) {
            return null;
        }
        Map<BackendRenderPipeline.CreateInfo.Shader, String> decompiled = new Reference2ReferenceArrayMap<>();
        for (int i = 0; i < createInfo.shaders().size(); i++) {
            decompiled.put(createInfo.shaders().get(i), tracked.entry().glsl().get(i));
        }
        current.glslHits.incrementAndGet();
        return decompiled;
    }

    /** Called with what the patched {@code decompileShaders} returns, as it returns. */
    public static Map<BackendRenderPipeline.CreateInfo.Shader, String> decompiledShaders(Map<BackendRenderPipeline.CreateInfo.Shader, String> decompiled,
                                                                                      BackendRenderPipeline.CreateInfo createInfo) {
        Session current = session;
        Tracked tracked = current == null || decompiled == null ? null : current.tracked.get(createInfo);
        if (tracked == null) {
            return decompiled;
        }
        List<String> glsl = new ArrayList<>(createInfo.shaders().size());
        for (BackendRenderPipeline.CreateInfo.Shader shader : createInfo.shaders()) {
            String source = decompiled.get(shader);
            if (source == null) {
                return decompiled;
            }
            glsl.add(source);
        }
        if (tracked.check() != null && tracked.check().glsl() != null) {
            current.glslChecks.result(tracked.check().glsl().equals(glsl), createInfo.name());
        } else {
            current.glslMisses.incrementAndGet();
            current.dirty = true;
        }
        current.pipelines.put(tracked.entry().location(), tracked.entry().withGlsl(List.copyOf(glsl)));
        return decompiled;
    }

    /**
     * Called at the start of the patched {@code ShaderManager.apply}, once the reload's pipelines
     * are compiled: reports how the cache did and, if anything was missing from it, saves this
     * reload's pipelines off the thread that's loading.
     */
    public static void reloaded() {
        Session current = session;
        session = null;
        Loaded loaded = current == null ? null : current.loaded.getNow(null);
        if (loaded == null) {
            return;
        }
        LOGGER.debug("Shaders from the cache: {} of {} pipelines, GLSL for {}; {} ms since loading began", current.hits.get(),
                current.hits.get() + current.misses.get(), current.glslHits.get(), (System.nanoTime() - current.started) / 1_000_000);
        if (VERIFY && loaded.contents() != null) {
            List<Checks> all = List.of(current.pipelineChecks, current.glslChecks);
            if (all.stream().allMatch(Checks::passed)) {
                LOGGER.info("Shader cache: everything cached matches vanilla's: {} pipelines' SPIR-V and bindings, {} pipelines' GLSL",
                        current.pipelineChecks.matches.get(), current.glslChecks.matches.get());
            } else {
                all.stream().filter(checks -> !checks.passed()).forEach(checks -> LOGGER.error("Shader cache: {} of the {} differ from vanilla's, such as {}",
                        checks.differences.size(), checks.what, checks.differences.subList(0, Math.min(5, checks.differences.size()))));
            }
        }
        if (current.dirty) {
            CompletableFuture.runAsync(() -> save(current, loaded), Util.ioPool());
        }
    }

    /** The current session, if it can use or fill the cache and the pipeline compiles from its sources. */
    private static Session active(ShaderSource source) {
        Session current = session;
        return current == null || source != current.configs || current.loaded.join() == null ? null : current;
    }

    /** The key and file for these packs and this device, and what's cached there; null if they can't be cached. */
    private static Loaded open(ResourceManager resources) {
        try {
            String packs = PackFingerprints.of(resources);
            if (packs == null) {
                LOGGER.debug("Not caching shaders: a resource pack is of a kind Quench can't fingerprint");
                return null;
            }
            DeviceInfo device = RenderSystem.getDevice().getDeviceInfo();
            StringBuilder inputs = new StringBuilder("Quench shader cache ").append(ShaderCacheFile.VERSION).append('\n')
                    .append(SharedConstants.getCurrentVersion().name()).append('\n')
                    .append("renderdoc ").append(SharedConstants.IS_RENDERDOC_ATTACHED).append('\n')
                    .append(device.backendName()).append('\n').append(device.name()).append('\n').append(device.vendorName()).append('\n')
                    .append(device.driverInfo()).append('\n').append("z0to1 ").append(device.isZZeroToOne()).append('\n')
                    .append(device.features()).append('\n').append(device.hintsAndWorkarounds()).append('\n');
            Mods.all().forEach(mod -> inputs.append(mod.id()).append(' ').append(mod.version()).append('\n'));
            inputs.append(packs);
            String key = sha256(inputs.toString());
            Path file = Minecraft.getInstance().gameDirectory.toPath().resolve(".quench").resolve("cache").resolve("shaders")
                    .resolve(PREFIX + key.substring(0, 24) + SUFFIX);
            return new Loaded(key, file, read(file, key));
        } catch (RuntimeException e) {
            LOGGER.warn("Couldn't work out the shader cache's key; compiling shaders as usual", e);
            return null;
        }
    }

    private static ShaderCacheFile.Contents read(Path file, String key) {
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            return ShaderCacheFile.read(file, key);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Couldn't read the shader cache {}; compiling shaders as usual", file, e);
            return null;
        }
    }

    /**
     * A pipeline's fingerprint: its definition and its stages' sources. The packs' shader includes
     * are covered by the cache's key instead.
     */
    static String fingerprint(RenderPipeline pipeline, ShaderSource source) {
        StringBuilder inputs = new StringBuilder(pipeline.getLocation().toString()).append('\n');
        for (ShaderType type : ShaderType.values()) {
            Identifier id = pipeline.getShaders().get(type);
            if (id != null) {
                String text = source.getShader(id, type);
                inputs.append(type).append(' ').append(id).append(' ').append(text == null ? "missing" : sha256(text)).append('\n');
            }
        }
        ShaderDefines defines = pipeline.getShaderDefines();
        inputs.append(new TreeMap<>(defines.values())).append(' ').append(new TreeSet<>(defines.flags())).append('\n');
        for (VertexFormat format : pipeline.getVertexFormatBindings()) {
            inputs.append(format == null ? "none" : format.getElements() + " " + format.getVertexSize() + " " + format.getStepRate()).append('\n');
        }
        // Sorted: the pipeline's uniforms come out in a different order every launch, and compiling
        // only looks them up by name
        inputs.append(BindGroupLayout.flattenUniforms(pipeline.getBindGroupLayouts()).stream().map(Object::toString).sorted().toList())
                .append('\n').append(pipeline.pushConstantSize());
        return sha256(inputs.toString());
    }

    /** What vanilla compiled for a pipeline, copied for the cache. */
    private static ShaderCacheFile.Pipeline record(BackendRenderPipeline.CreateInfo created, RenderPipeline pipeline, ShaderSource source) {
        List<ShaderCacheFile.Stage> stages = new ArrayList<>(created.shaders().size());
        for (BackendRenderPipeline.CreateInfo.Shader shader : created.shaders()) {
            ByteBuffer spirv = shader.module().spv().duplicate();
            byte[] bytes = new byte[spirv.remaining()];
            spirv.get(bytes);
            stages.add(new ShaderCacheFile.Stage(shader.name(), shader.entryPoint(), shader.module().type().name(), bytes));
        }
        List<int[]> vertexBuffers = new ArrayList<>(created.vertexBuffers().size());
        created.vertexBuffers().forEach(buffer -> vertexBuffers.add(new int[] {buffer.bufferSlot(), buffer.stride(), buffer.stepRate()}));
        List<ShaderCacheFile.Attrib> attribs = new ArrayList<>(created.attribBindings().size());
        created.attribBindings().forEach(attrib -> attribs.add(new ShaderCacheFile.Attrib(attrib.bufferSlot(), attrib.location(), attrib.offset(), attrib.format().name())));
        List<String> uniforms = new ArrayList<>(created.uniforms().size());
        created.uniforms().forEach(uniform -> uniforms.add(uniform.name()));
        return new ShaderCacheFile.Pipeline(created.name(), fingerprint(pipeline, source), List.copyOf(stages), List.copyOf(vertexBuffers),
                List.copyOf(attribs), List.copyOf(uniforms), null);
    }

    /**
     * A pipeline's create info made from the cache, as vanilla's own code makes it: each stage's
     * SPIR-V in a module of its own, which vanilla closes once the pipeline is built, the uniforms
     * the pipeline defines in the order they were bound, and everything else from the pipeline.
     * Null, with nothing added, if the entry doesn't fit the pipeline.
     */
    private static BackendRenderPipeline.CreateInfo build(ShaderCacheFile.Pipeline cached, RenderPipeline pipeline,
                                                          ReferenceArrayList<BackendRenderPipeline.CreateInfo.Shader> shaders,
                                                          Object2IntOpenHashMap<String> uniformBindings) {
        int added = 0;
        try {
            Map<String, BindGroupLayout.UniformDescription> defined = new HashMap<>();
            BindGroupLayout.flattenUniforms(pipeline.getBindGroupLayouts()).forEach(uniform -> defined.put(uniform.name(), uniform));
            List<BindGroupLayout.UniformDescription> uniforms = new ArrayList<>(cached.uniforms().size());
            for (String name : cached.uniforms()) {
                BindGroupLayout.UniformDescription uniform = defined.get(name);
                if (uniform == null) {
                    throw new IllegalStateException("the pipeline has no uniform " + name);
                }
                uniforms.add(new BindGroupLayout.UniformDescription(uniform.name(), uniform.type(), uniform.gpuFormat()));
            }
            List<BackendRenderPipeline.CreateInfo.VertexBuffer> vertexBuffers = new ArrayList<>(cached.vertexBuffers().size());
            cached.vertexBuffers().forEach(buffer -> vertexBuffers.add(new BackendRenderPipeline.CreateInfo.VertexBuffer(buffer[0], buffer[1], buffer[2])));
            List<BackendRenderPipeline.CreateInfo.AttribBinding> attribs = new ArrayList<>(cached.attribBindings().size());
            for (ShaderCacheFile.Attrib attrib : cached.attribBindings()) {
                attribs.add(new BackendRenderPipeline.CreateInfo.AttribBinding(attrib.bufferSlot(), attrib.location(), attrib.offset(), GpuFormat.valueOf(attrib.format())));
            }
            for (ShaderCacheFile.Stage stage : cached.stages()) {
                ShaderType type = ShaderType.valueOf(stage.type());
                ByteBuffer spirv = MemoryUtil.memAlloc(stage.spirv().length);
                spirv.put(stage.spirv()).flip();
                shaders.add(new BackendRenderPipeline.CreateInfo.Shader(stage.name(), stage.entryPoint(), new SPIRVModule(spirv, type)));
                added++;
            }
            BackendRenderPipeline.CreateInfo created = new BackendRenderPipeline.CreateInfo(pipeline.getLocation().toString(), List.copyOf(shaders),
                    List.copyOf(vertexBuffers), List.copyOf(attribs), List.copyOf(uniforms), pipeline.pushConstantSize(), pipeline.getDepthStencilState(),
                    pipeline.getPolygonMode(), pipeline.isCull(), pipeline.getColorTargetStates(), pipeline.getPrimitiveTopology());
            // Vanilla binds each uniform as it first meets it, which is the order the uniforms are in
            for (int binding = 0; binding < uniforms.size(); binding++) {
                uniformBindings.put(uniforms.get(binding).name(), binding);
            }
            return created;
        } catch (RuntimeException e) {
            LOGGER.warn("Couldn't use the cached shaders of {}; compiling them", pipeline.getLocation(), e);
            for (; added > 0; added--) {
                shaders.remove(shaders.size() - 1).module().close();
            }
            return null;
        }
    }

    private static void save(Session current, Loaded loaded) {
        long start = System.nanoTime();
        try {
            List<ShaderCacheFile.Pipeline> pipelines = new ArrayList<>(current.pipelines.values());
            pipelines.sort(Comparator.comparing(ShaderCacheFile.Pipeline::location));
            ShaderCacheFile.write(loaded.file(), loaded.key(), pipelines);
            prune(loaded.file());
            LOGGER.debug("Cached {} pipelines' shaders in {} ms ({} KB)", pipelines.size(), (System.nanoTime() - start) / 1_000_000,
                    Files.size(loaded.file()) / 1024);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Couldn't save the shader cache", e);
        }
    }

    /** Deletes older shader cache entries beyond the newest few. */
    private static void prune(Path current) throws IOException {
        List<Path> entries = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(current.getParent(), PREFIX + "*" + SUFFIX)) {
            files.forEach(entries::add);
        }
        entries.sort(Comparator.comparing((Path path) -> {
            try {
                return Files.getLastModifiedTime(path).toMillis();
            } catch (IOException e) {
                return 0L;
            }
        }).reversed());
        for (Path old : entries.subList(Math.min(KEEP, entries.size()), entries.size())) {
            if (!old.equals(current)) {
                Files.deleteIfExists(old);
            }
        }
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A reload's key and cache file, and what the file held for it, if anything. */
    private record Loaded(String key, Path file, ShaderCacheFile.Contents contents) {
    }

    /**
     * A create info this reload made, from the cache or compiled, with what it came from.
     *
     * @param check when verifying, the cached entry to compare vanilla's with
     */
    private record Tracked(ShaderCacheFile.Pipeline entry, boolean fromCache, ShaderCacheFile.Pipeline check) {
    }

    /** One resource reload's use of the cache, and what it compiled, kept to save. */
    private static final class Session {
        final long started = System.nanoTime();
        /** The key, file and cached contents, once read; null if these packs can't be cached. */
        final CompletableFuture<Loaded> loaded;
        /** The shader sources the reload compiles from, once loaded. */
        volatile ShaderSource configs;
        /** Each create info this reload made, by identity, for its GLSL. */
        final Map<BackendRenderPipeline.CreateInfo, Tracked> tracked = Collections.synchronizedMap(new IdentityHashMap<>());
        /** What each pipeline gave, by location, to save. */
        final Map<String, ShaderCacheFile.Pipeline> pipelines = new ConcurrentHashMap<>();
        /** Something cacheable wasn't in the cache, so this reload's pipelines are saved. */
        volatile boolean dirty;
        final AtomicInteger hits = new AtomicInteger();
        final AtomicInteger misses = new AtomicInteger();
        final AtomicInteger glslHits = new AtomicInteger();
        final AtomicInteger glslMisses = new AtomicInteger();
        final Checks pipelineChecks = new Checks("pipelines' SPIR-V and bindings");
        final Checks glslChecks = new Checks("pipelines' GLSL");

        Session(CompletableFuture<Loaded> loaded) {
            this.loaded = loaded.exceptionally(e -> {
                LOGGER.warn("Couldn't open the shader cache; compiling shaders as usual", e);
                return null;
            });
        }

        /** The cached entry for a pipeline, if there's one with a matching fingerprint. */
        ShaderCacheFile.Pipeline cached(RenderPipeline pipeline, ShaderSource source) {
            ShaderCacheFile.Contents contents = loaded.join().contents();
            if (contents == null) {
                return null;
            }
            try {
                ShaderCacheFile.Pipeline cached = contents.pipeline(pipeline.getLocation().toString());
                return cached != null && cached.fingerprint().equals(fingerprint(pipeline, source)) ? cached : null;
            } catch (RuntimeException e) {
                LOGGER.warn("Couldn't read the cached shaders of {}; compiling them", pipeline.getLocation(), e);
                return null;
            }
        }
    }

    /** What a verifying launch found for one part of the cache. */
    private static final class Checks {
        final String what;
        final AtomicInteger matches = new AtomicInteger();
        final List<String> differences = Collections.synchronizedList(new ArrayList<>());

        Checks(String what) {
            this.what = what;
        }

        void result(boolean same, String example) {
            if (same) {
                matches.incrementAndGet();
            } else {
                differences.add(example);
            }
        }

        boolean passed() {
            return differences.isEmpty();
        }
    }
}
