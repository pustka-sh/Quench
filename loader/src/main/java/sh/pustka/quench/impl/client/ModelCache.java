package sh.pustka.quench.impl.client;

import java.io.IOException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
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
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.renderer.block.dispatch.ModelState;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.resources.model.BlockStateModelLoader;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.ModelDebugName;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.client.resources.model.UnbakedModel;
import net.minecraft.client.resources.model.cuboid.UnbakedCuboidGeometry;
import net.minecraft.client.resources.model.geometry.QuadCollection;
import net.minecraft.client.resources.model.geometry.UnbakedGeometry;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.client.resources.model.sprite.TextureSlots;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.Util;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.impl.Mods;

/**
 * Quench's model cache. Loading models means reading and parsing every block model's JSON, working
 * out which models need which, grouping block states that look alike, and baking each model into
 * quads. Most of that gives the same answer every launch until a resource pack or mod changes, so
 * Quench keeps it in {@code .quench/cache/models} in the game folder:
 * <ul>
 *   <li>every block model as parsed ({@link CachedModels}), so the JSON isn't read again;</li>
 *   <li>the quads baked for each block model in each rotation, and for each layer of each
 *       generated item model ({@link CachedGeometry});</li>
 *   <li>which block states look alike, which tells the game what to redraw.</li>
 * </ul>
 *
 * <p>Vanilla's own code still does the rest from those: it reads the blockstate and item
 * definitions, works out which models they need, and builds every block and item model from the
 * cached parts. So mods' models of other kinds, and anything built on vanilla's models, keep
 * working, and the models come out equal to vanilla's: rebuilt with vanilla's constructors, in
 * vanilla's order, sharing what vanilla shares. The one order that can differ is that of a
 * generated item's side faces, which vanilla's own changes from launch to launch.
 * {@code -Dquench.modelCache.verify=true} also builds everything vanilla's way and compares.
 * An entry is keyed by the game version, the mods,
 * the mipmap level and a fingerprint of every resource pack, so changing any of them starts
 * afresh. {@code -Dquench.modelCache=false} turns the cache off.
 */
public final class ModelCache {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    private static final boolean VERIFY = Boolean.getBoolean("quench.modelCache.verify");
    /** Entries kept: the current one and the one before, as for the other caches. */
    private static final int KEEP = 2;
    private static final String PREFIX = "models-";
    private static final String SUFFIX = ".models";
    /** Set while vanilla's own {@code loadBlockModels} should run, when Quench calls it. */
    private static final ThreadLocal<Boolean> VANILLA = new ThreadLocal<>();
    /** The current resource reload's use of the cache. */
    private static volatile Session session;

    private ModelCache() {
    }

    /**
     * Called at the start of the patched {@code ModelManager.loadBlockModels}, which starts each
     * reload's model loading; this starts a new session too.
     *
     * @return the parsed models, or null to let vanilla parse them
     */
    public static CompletableFuture<Map<Identifier, UnbakedModel>> loadBlockModels(ResourceManager resources, Executor executor) {
        if (VANILLA.get() != null || Vanilla.LOAD_BLOCK_MODELS == null) {
            return null;
        }
        Session current = new Session(CompletableFuture.supplyAsync(() -> open(resources), executor));
        session = current;
        return current.loaded.thenCompose(loaded -> {
            Map<Identifier, UnbakedModel> cached = loaded == null || loaded.cached() == null ? null : loaded.cached().models();
            if (cached != null && !VERIFY) {
                current.models = cached;
                current.modelsFromCache = true;
                return CompletableFuture.completedFuture(cached);
            }
            return Vanilla.loadBlockModels(resources, executor).thenApply(fresh -> {
                if (loaded != null) {
                    if (cached != null) {
                        current.compareModels(cached, fresh);
                    } else if (CachedModels.encodable(fresh)) {
                        current.dirty = true;
                    }
                    current.models = fresh;
                }
                return fresh;
            });
        });
    }

    /**
     * Called at the start of the patched {@code ModelGroupCollector.build}.
     *
     * @return the cached groups, or null to let vanilla work them out
     */
    public static Object2IntMap<BlockState> modelGroups(BlockColors colors, BlockStateModelLoader.LoadedModels models) {
        Session current = active();
        if (current == null || VERIFY) {
            return null;
        }
        Object2IntMap<BlockState> cached = current.cachedGroups();
        if (cached != null) {
            current.groups = cached;
            current.groupsFromCache = true;
        }
        return cached;
    }

    /** Called with what the patched {@code ModelGroupCollector.build} returns, as it returns. */
    public static Object2IntMap<BlockState> builtModelGroups(Object2IntMap<BlockState> groups) {
        Session current = active();
        if (current != null) {
            Object2IntMap<BlockState> cached = current.cachedGroups();
            if (cached != null) {
                current.compareGroups(cached, groups);
            } else {
                current.dirty = true;
            }
            current.groups = groups;
        }
        return groups;
    }

    /**
     * Called at the start of the patched {@code ModelManager.loadModels}, with the block and item
     * atlases, before anything is baked: the cached geometry is only used if every sprite it uses
     * is in the same atlas at the same place.
     */
    public static void atlases(SpriteLoader.Preparations blocks, SpriteLoader.Preparations items) {
        Session current = active();
        if (current == null) {
            return;
        }
        Cached cached = current.loaded.join().cached();
        if (cached == null || cached.tables() == null) {
            return;
        }
        StringBuilder why = new StringBuilder();
        current.resolved = CachedGeometry.resolve(cached.tables(), blocks, items, why);
        if (current.resolved == null) {
            LOGGER.debug("Not using the cached model geometry: {}", why);
            current.dirty = true;
        }
    }

    /**
     * Replaces vanilla's calls to {@code UnbakedGeometry.bake} where a resolved model bakes its
     * geometry, inside vanilla's own cache of one bake per model and rotation.
     */
    public static QuadCollection bake(UnbakedGeometry geometry, TextureSlots slots, ModelBaker baker, ModelState state, ModelDebugName name) {
        Session current = session;
        int stateIndex;
        if (current == null || geometry.getClass() != UnbakedCuboidGeometry.class || (stateIndex = CachedGeometry.stateIndex(state)) < 0) {
            return geometry.bake(slots, baker, state, name);
        }
        Loaded loaded = current.loaded.join();
        if (loaded == null) {
            return geometry.bake(slots, baker, state, name);
        }
        CachedGeometry.GeometryKey key = new CachedGeometry.GeometryKey(name.debugName(), stateIndex);
        QuadCollection cached = current.cachedGeometry(key, baker);
        if (cached != null && !VERIFY) {
            current.geometry.put(key, cached);
            current.geometryHits.incrementAndGet();
            return cached;
        }
        QuadCollection fresh = geometry.bake(slots, baker, state, name);
        if (cached != null) {
            if (CachedGeometry.same(cached, fresh)) {
                current.geometryChecks.match();
            } else {
                current.geometryChecks.differ(key.toString());
            }
            current.geometry.put(key, fresh);
        } else if (CachedGeometry.encodable(fresh)) {
            current.geometryMisses.incrementAndGet();
            current.dirty = true;
            current.geometry.put(key, fresh);
        }
        return fresh;
    }

    /**
     * Called at the start of the patched {@code ItemModelGenerator.ItemLayerKey.compute}, which
     * bakes one layer of a generated item model, once per sprite, rotation and layer.
     *
     * @return the cached quads, or null to let vanilla bake them
     */
    public static QuadCollection itemLayer(Material.Baked material, ModelState state, int layer, ModelBaker baker) {
        Session current = session;
        if (current == null || VERIFY || current.loaded.join() == null) {
            return null;
        }
        CachedGeometry.LayerKey key = CachedGeometry.layerKey(material, state, layer);
        QuadCollection cached = key == null ? null : current.cachedLayer(key, baker);
        if (cached != null) {
            current.layers.put(key, cached);
            current.layerHits.incrementAndGet();
        }
        return cached;
    }

    /** Called with what the patched {@code ItemLayerKey.compute} returns, as it returns. */
    public static QuadCollection bakedItemLayer(QuadCollection quads, Material.Baked material, ModelState state, int layer, ModelBaker baker) {
        Session current = session;
        if (current == null || current.loaded.join() == null) {
            return quads;
        }
        CachedGeometry.LayerKey key = CachedGeometry.layerKey(material, state, layer);
        if (key == null) {
            return quads;
        }
        QuadCollection cached = VERIFY ? current.cachedLayer(key, baker) : null;
        if (cached != null) {
            // Vanilla's own order of a layer's side faces changes from launch to launch
            if (CachedGeometry.sameInAnyOrder(cached, quads)) {
                current.layerChecks.match();
            } else {
                current.layerChecks.differ(key.toString());
            }
            current.layers.put(key, quads);
        } else if (CachedGeometry.encodable(quads)) {
            current.layerMisses.incrementAndGet();
            current.dirty = true;
            current.layers.put(key, quads);
        }
        return quads;
    }

    /**
     * Called at the start of the patched {@code ModelManager.apply}, once every model is built:
     * reports how the cache did and, if anything was missing from it, saves this reload's models
     * off the thread that's loading.
     */
    public static void reloaded() {
        Session current = session;
        session = null;
        Loaded loaded = current == null ? null : current.loaded.getNow(null);
        if (loaded == null) {
            return;
        }
        LOGGER.debug("Models from the cache: parsed models {}, block groups {}, block geometry {} of {}, item layers {} of {}; {} ms since loading began",
                current.modelsFromCache ? "yes" : "no", current.groupsFromCache ? "yes" : "no",
                current.geometryHits.get(), current.geometryHits.get() + current.geometryMisses.get(),
                current.layerHits.get(), current.layerHits.get() + current.layerMisses.get(), (System.nanoTime() - current.started) / 1_000_000);
        if (VERIFY && loaded.cached() != null) {
            current.reportChecks();
        }
        if (current.dirty) {
            CompletableFuture.runAsync(() -> save(current, loaded), Util.ioPool());
        }
    }

    /** The current session, if it can use or fill the cache. */
    private static Session active() {
        Session current = session;
        return current == null || current.loaded.join() == null ? null : current;
    }

    /** The key and file for these packs, and what's cached there; null if they can't be cached. */
    private static Loaded open(ResourceManager resources) {
        try {
            String packs = PackFingerprints.of(resources);
            if (packs == null) {
                LOGGER.debug("Not caching models: a resource pack is of a kind Quench can't fingerprint");
                return null;
            }
            StringBuilder inputs = new StringBuilder("Quench model cache ").append(ModelCacheFile.VERSION).append('\n')
                    .append(SharedConstants.getCurrentVersion().name()).append('\n')
                    .append("mipmaps ").append(Minecraft.getInstance().options.mipmapLevels().get()).append('\n');
            Mods.all().forEach(mod -> inputs.append(mod.id()).append(' ').append(mod.version()).append('\n'));
            inputs.append(packs);
            String key = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(inputs.toString().getBytes(StandardCharsets.UTF_8)));
            Path file = folder().resolve(PREFIX + key.substring(0, 24) + SUFFIX);
            return new Loaded(key, file, read(file, key));
        } catch (NoSuchAlgorithmException | RuntimeException e) {
            LOGGER.warn("Couldn't work out the model cache's key; loading models as usual", e);
            return null;
        }
    }

    /** What's cached for a key, or null if nothing usable is. Each part that can't be read is left out. */
    private static Cached read(Path file, String key) {
        if (!Files.isRegularFile(file)) {
            return null;
        }
        long start = System.nanoTime();
        ModelCacheFile.Contents contents;
        try {
            contents = ModelCacheFile.read(file, key);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Couldn't read the model cache {}; loading models as usual", file, e);
            return null;
        }
        if (contents == null) {
            return null;
        }
        String[] strings = contents.strings();
        Map<Identifier, UnbakedModel> models = part("parsed models", file,
                () -> CachedModels.decode(contents.section(ModelCacheFile.Section.MODELS), strings));
        CachedGeometry.Tables tables = part("geometry tables", file,
                () -> CachedGeometry.readTables(contents.section(ModelCacheFile.Section.GEOMETRY_TABLES), strings));
        Map<CachedGeometry.GeometryKey, Integer> geometry = tables == null ? Map.of() : part("block geometry", file,
                () -> CachedGeometry.readGeometryIndex(contents.section(ModelCacheFile.Section.GEOMETRY), strings));
        Map<CachedGeometry.LayerKey, Integer> layers = tables == null ? Map.of() : part("item layers", file,
                () -> CachedGeometry.readLayerIndex(contents.section(ModelCacheFile.Section.ITEM_LAYERS), strings));
        LOGGER.debug("Read the model cache in {} ms: {} parsed models, {} block geometries, {} item layers",
                (System.nanoTime() - start) / 1_000_000, models == null ? 0 : models.size(), geometry == null ? 0 : geometry.size(), layers == null ? 0 : layers.size());
        return new Cached(models, tables, geometry == null ? Map.of() : geometry, contents.section(ModelCacheFile.Section.GEOMETRY),
                layers == null ? Map.of() : layers, contents.section(ModelCacheFile.Section.ITEM_LAYERS), contents.section(ModelCacheFile.Section.GROUPS));
    }

    private interface Part<T> {
        T read();
    }

    private static <T> T part(String what, Path file, Part<T> part) {
        try {
            return part.read();
        } catch (RuntimeException e) {
            LOGGER.warn("Couldn't read the {} in the model cache {}; making them as usual", what, file, e);
            return null;
        }
    }

    /** Writes everything this reload made to the cache file, then deletes older entries. */
    private static void save(Session current, Loaded loaded) {
        long start = System.nanoTime();
        try {
            ModelCacheFile.Strings strings = new ModelCacheFile.Strings();
            Map<ModelCacheFile.Section, byte[]> sections = new EnumMap<>(ModelCacheFile.Section.class);
            byte[] models = current.models == null ? null : CachedModels.encode(current.models, strings);
            if (models != null) {
                sections.put(ModelCacheFile.Section.MODELS, models);
            }
            CachedGeometry.Encoder encoder = new CachedGeometry.Encoder(strings);
            sections.put(ModelCacheFile.Section.GEOMETRY, encoder.geometry(current.geometry));
            sections.put(ModelCacheFile.Section.ITEM_LAYERS, encoder.layers(current.layers));
            sections.put(ModelCacheFile.Section.GEOMETRY_TABLES, encoder.tables());
            if (current.groups != null) {
                sections.put(ModelCacheFile.Section.GROUPS, encodeGroups(current.groups));
            }
            ModelCacheFile.write(loaded.file(), loaded.key(), strings, sections);
            prune(loaded.file());
            LOGGER.debug("Cached {} parsed models, {} geometries and the block groups in {} ms ({} KB)",
                    models == null ? 0 : current.models.size(), encoder.written(), (System.nanoTime() - start) / 1_000_000, Files.size(loaded.file()) / 1024);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Couldn't save the model cache", e);
        }
    }

    /** Which block states look alike: each state with a group, by its number, with the group. */
    private static byte[] encodeGroups(Object2IntMap<BlockState> groups) {
        ModelCacheFile.Out out = new ModelCacheFile.Out();
        out.writeInt(Block.BLOCK_STATE_REGISTRY.size());
        out.writeInt(groups.size());
        for (Object2IntMap.Entry<BlockState> entry : groups.object2IntEntrySet()) {
            out.writeInt(Block.getId(entry.getKey())).writeInt(entry.getIntValue());
        }
        return out.toByteArray();
    }

    /** The groups in a section, or null if it's empty or for a different set of block states. */
    private static Object2IntMap<BlockState> decodeGroups(ByteBuffer in) {
        if (!in.hasRemaining() || in.getInt() != Block.BLOCK_STATE_REGISTRY.size()) {
            return null;
        }
        int count = ModelCacheFile.count(in);
        Object2IntMap<BlockState> groups = new Object2IntOpenHashMap<>(count);
        groups.defaultReturnValue(-1);
        for (int i = 0; i < count; i++) {
            BlockState state = Block.stateById(in.getInt());
            groups.put(state, in.getInt());
        }
        return groups;
    }

    /** Deletes older model cache entries beyond the newest few. */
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

    private static Path folder() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve(".quench").resolve("cache").resolve("models");
    }

    /** A reload's key and cache file, and what the file held for it, if anything. */
    private record Loaded(String key, Path file, Cached cached) {
    }

    /** What a cache file held: each part, or null or empty where it had none. */
    private record Cached(Map<Identifier, UnbakedModel> models, CachedGeometry.Tables tables,
                          Map<CachedGeometry.GeometryKey, Integer> geometryIndex, ByteBuffer geometry,
                          Map<CachedGeometry.LayerKey, Integer> layerIndex, ByteBuffer layers, ByteBuffer groups) {
    }

    /** One resource reload's use of the cache, and what it made, kept to save. */
    private static final class Session {
        final long started = System.nanoTime();
        /** The key, file and cached contents, once read; null if these packs can't be cached. */
        final CompletableFuture<Loaded> loaded;
        volatile Map<Identifier, UnbakedModel> models;
        volatile Object2IntMap<BlockState> groups;
        final Map<CachedGeometry.GeometryKey, QuadCollection> geometry = new ConcurrentHashMap<>();
        final Map<CachedGeometry.LayerKey, QuadCollection> layers = new ConcurrentHashMap<>();
        /** The cached geometry's sprites in this reload's atlases; null until then, or if they moved. */
        volatile CachedGeometry.Resolved resolved;
        private volatile Object2IntMap<BlockState> cachedGroups;
        private volatile boolean groupsDecoded;
        volatile boolean modelsFromCache;
        volatile boolean groupsFromCache;
        /** Something cacheable wasn't in the cache, so this reload's models are saved. */
        volatile boolean dirty;
        final AtomicInteger geometryHits = new AtomicInteger();
        final AtomicInteger geometryMisses = new AtomicInteger();
        final AtomicInteger layerHits = new AtomicInteger();
        final AtomicInteger layerMisses = new AtomicInteger();
        final Checks modelChecks = new Checks("parsed models");
        final Checks groupChecks = new Checks("block groups");
        final Checks geometryChecks = new Checks("block geometries");
        final Checks layerChecks = new Checks("item layers");

        Session(CompletableFuture<Loaded> loaded) {
            this.loaded = loaded.exceptionally(e -> {
                LOGGER.warn("Couldn't open the model cache; loading models as usual", e);
                return null;
            });
        }

        QuadCollection cachedGeometry(CachedGeometry.GeometryKey key, ModelBaker baker) {
            Cached cached = loaded.join().cached();
            CachedGeometry.Resolved sprites = resolved;
            Integer offset = cached == null || sprites == null ? null : cached.geometryIndex().get(key);
            return offset == null ? null : decode(cached.geometry(), offset, sprites, baker, key);
        }

        QuadCollection cachedLayer(CachedGeometry.LayerKey key, ModelBaker baker) {
            Cached cached = loaded.join().cached();
            CachedGeometry.Resolved sprites = resolved;
            Integer offset = cached == null || sprites == null ? null : cached.layerIndex().get(key);
            return offset == null ? null : decode(cached.layers(), offset, sprites, baker, key);
        }

        private QuadCollection decode(ByteBuffer section, int offset, CachedGeometry.Resolved sprites, ModelBaker baker, Object key) {
            try {
                return CachedGeometry.decode(section, offset, sprites, baker.interner());
            } catch (RuntimeException e) {
                LOGGER.warn("Couldn't read the cached geometry of {}; not using the cached geometry", key, e);
                resolved = null;
                dirty = true;
                return null;
            }
        }

        Object2IntMap<BlockState> cachedGroups() {
            if (!groupsDecoded) {
                synchronized (this) {
                    if (!groupsDecoded) {
                        Cached cached = loaded.join().cached();
                        try {
                            cachedGroups = cached == null ? null : decodeGroups(cached.groups().duplicate());
                        } catch (RuntimeException e) {
                            LOGGER.warn("Couldn't read the cached block groups; working them out as usual", e);
                        }
                        groupsDecoded = true;
                    }
                }
            }
            return cachedGroups;
        }

        void compareModels(Map<Identifier, UnbakedModel> cached, Map<Identifier, UnbakedModel> fresh) {
            if (!cached.keySet().equals(fresh.keySet())) {
                modelChecks.differ("the set of models: " + cached.size() + " cached vs " + fresh.size());
            }
            fresh.forEach((id, model) -> {
                UnbakedModel mine = cached.get(id);
                if (mine == null || !CachedModels.same(mine, model)) {
                    modelChecks.differ(id.toString());
                } else {
                    modelChecks.match();
                }
            });
        }

        /** Whether the cached groups split the block states the same way as vanilla's; the numbers can differ. */
        void compareGroups(Object2IntMap<BlockState> cached, Object2IntMap<BlockState> fresh) {
            Map<Integer, Integer> mine = new HashMap<>();
            Map<Integer, Integer> theirs = new HashMap<>();
            for (BlockState state : Block.BLOCK_STATE_REGISTRY) {
                int a = cached.getInt(state);
                int b = fresh.getInt(state);
                boolean special = a <= 0 || b <= 0;
                if (special ? a != b : mine.computeIfAbsent(a, k -> b) != b || theirs.computeIfAbsent(b, k -> a) != a) {
                    groupChecks.differ(state.toString());
                } else {
                    groupChecks.match();
                }
            }
        }

        void reportChecks() {
            List<Checks> all = List.of(modelChecks, groupChecks, geometryChecks, layerChecks);
            if (all.stream().allMatch(Checks::passed)) {
                LOGGER.info("Model cache: everything cached matches vanilla's: {} parsed models, {} block states' groups, {} block geometries, {} item layers",
                        modelChecks.matches.get(), groupChecks.matches.get(), geometryChecks.matches.get(), layerChecks.matches.get());
            } else {
                for (Checks checks : all) {
                    if (!checks.passed()) {
                        LOGGER.error("Model cache: {} of the {} differ from vanilla's, such as {}",
                                checks.differences.size(), checks.what, checks.differences.subList(0, Math.min(5, checks.differences.size())));
                    }
                }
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

        void match() {
            matches.incrementAndGet();
        }

        void differ(String example) {
            differences.add(example);
        }

        boolean passed() {
            return differences.isEmpty();
        }
    }

    /** Vanilla's private {@code ModelManager.loadBlockModels}, which reads and parses every block model. */
    private static final class Vanilla {
        static final MethodHandle LOAD_BLOCK_MODELS = find();

        private static MethodHandle find() {
            try {
                return MethodHandles.privateLookupIn(ModelManager.class, MethodHandles.lookup()).findStatic(ModelManager.class, "loadBlockModels",
                        MethodType.methodType(CompletableFuture.class, ResourceManager.class, Executor.class));
            } catch (ReflectiveOperationException | RuntimeException e) {
                LOGGER.warn("Minecraft's ModelManager.loadBlockModels isn't there, so the model cache is off", e);
                return null;
            }
        }

        @SuppressWarnings("unchecked")
        static CompletableFuture<Map<Identifier, UnbakedModel>> loadBlockModels(ResourceManager resources, Executor executor) {
            VANILLA.set(Boolean.TRUE);
            try {
                return (CompletableFuture<Map<Identifier, UnbakedModel>>) LOAD_BLOCK_MODELS.invokeExact(resources, executor);
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable e) {
                throw new IllegalStateException(e);
            } finally {
                VANILLA.remove();
            }
        }
    }
}
