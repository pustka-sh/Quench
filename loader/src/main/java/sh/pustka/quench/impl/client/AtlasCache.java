package sh.pustka.quench.impl.client;

import java.io.IOException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.metadata.animation.AnimationMetadataSection;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.client.resources.metadata.texture.TextureMetadataSection;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.metadata.MetadataSectionType;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.Util;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.impl.Mods;

/**
 * Quench's atlas cache. Building an atlas means listing its sprites, reading and decoding every
 * PNG and its metadata, then stitching them together and making mipmaps. The first part gives the
 * same answer every launch until a resource pack or mod changes, so Quench keeps its result: each
 * sprite's decoded pixels and metadata, in {@code .quench/cache/atlases} in the game folder.
 *
 * <p>On a warm launch the patched {@code SpriteLoader.loadAndStitch} gets the sprites from there
 * and hands them to vanilla's own stitching, which makes the same layout and mipmaps from the same
 * sprites, and vanilla uploads them as always. So the atlases come out pixel-identical, by
 * construction; {@code -Dquench.atlasCache.verify=true} also builds each one vanilla's way and
 * compares every sprite at every mip level. A cache entry is keyed by the game version, the mods,
 * the atlas and a fingerprint of every resource pack ({@link PackFingerprints}), so changing any of
 * them builds the atlas afresh. {@code -Dquench.atlasCache=false} turns the cache off.
 *
 * <p>The pixels are copied as each sprite is created ({@link #created}), because mipmapping later
 * changes some sprites' base images in place.
 */
public final class AtlasCache {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    private static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("quench.atlasCache"));
    private static final boolean VERIFY = Boolean.getBoolean("quench.atlasCache.verify");
    /** Entries kept per atlas: the current one and the one before, as for the transform cache. */
    private static final int KEEP = 2;
    private static final String SUFFIX = ".atlas";
    /** Sprites made from the cache per task, so a big atlas spreads over the loading threads. */
    private static final int BATCH = 64;
    /** Set while vanilla's own {@code loadAndStitch} should run, when Quench calls it. */
    private static final ThreadLocal<Boolean> VANILLA = new ThreadLocal<>();
    /** Set while Quench makes sprites from the cache, which aren't recorded again. */
    private static final ThreadLocal<Boolean> FROM_CACHE = new ThreadLocal<>();
    /** How many atlases are being built vanilla's way to be cached; sprites are recorded while any are. */
    private static final AtomicInteger RECORDING = new AtomicInteger();
    /**
     * What each sprite recorded was created from. Sprites don't override {@code equals}, so this
     * goes by identity; whatever's left once nothing is recording, from an atlas that failed, is
     * cleared then.
     */
    private static final Map<SpriteContents, Inputs> INPUTS = new ConcurrentHashMap<>();

    /** What a sprite was created from, its pixels copied. */
    private record Inputs(Identifier name, FrameSize frameSize, NativeImage.Format format, int width, int height, byte[] pixels,
                          Optional<AnimationMetadataSection> animation, List<MetadataSectionType.WithValue<?>> extra,
                          Optional<TextureMetadataSection> texture) {
    }

    /** Where one atlas's cache entry is, and the key it was made with. */
    private record Entry(Identifier atlas, Path file, String key) {
    }

    private AtlasCache() {
    }

    /** Called at the end of the patched {@code SpriteContents} constructor, with its arguments. */
    public static void created(SpriteContents contents, Identifier name, FrameSize frameSize, NativeImage image,
                               Optional<AnimationMetadataSection> animation, List<MetadataSectionType.WithValue<?>> extra,
                               Optional<TextureMetadataSection> texture) {
        if (RECORDING.get() == 0 || FROM_CACHE.get() != null) {
            return;
        }
        INPUTS.put(contents, new Inputs(name, frameSize, image.format(), image.getWidth(), image.getHeight(), pixels(image),
                animation, List.copyOf(extra), texture));
    }

    /**
     * Called at the start of the patched {@code SpriteLoader.loadAndStitch}, with its arguments.
     *
     * @return the atlas's preparations, or null to let vanilla build it
     */
    public static CompletableFuture<SpriteLoader.Preparations> loadAndStitch(SpriteLoader loader, ResourceManager resources, Identifier atlas,
                                                                            int mipLevel, Executor executor, Set<MetadataSectionType<?>> metadata) {
        if (!ENABLED || VANILLA.get() != null || Stitching.HANDLE == null) {
            return null;
        }
        return CompletableFuture.supplyAsync(() -> entry(resources, atlas, metadata), executor)
                .thenCompose(entry -> load(entry, loader, resources, atlas, mipLevel, executor, metadata));
    }

    private static CompletableFuture<SpriteLoader.Preparations> load(Entry entry, SpriteLoader loader, ResourceManager resources, Identifier atlas,
                                                                    int mipLevel, Executor executor, Set<MetadataSectionType<?>> metadata) {
        if (entry == null) {
            return vanilla(loader, resources, atlas, mipLevel, executor, metadata);
        }
        return read(entry, metadata, executor).thenCompose(cached -> use(entry, cached, loader, resources, atlas, mipLevel, executor, metadata));
    }

    private static CompletableFuture<SpriteLoader.Preparations> use(Entry entry, List<SpriteContents> cached, SpriteLoader loader, ResourceManager resources,
                                                                   Identifier atlas, int mipLevel, Executor executor, Set<MetadataSectionType<?>> metadata) {
        if (cached != null && !VERIFY) {
            return CompletableFuture.completedFuture(Stitching.stitch(loader, cached, mipLevel, executor));
        }
        if (cached != null) {
            // Both ways, compared once every sprite has its mipmaps; vanilla's is the one used
            SpriteLoader.Preparations fromCache = Stitching.stitch(loader, cached, mipLevel, executor);
            return vanilla(loader, resources, atlas, mipLevel, executor, metadata).thenCompose(fresh ->
                    CompletableFuture.allOf(fresh.readyForUpload(), fromCache.readyForUpload()).thenApply(done -> {
                        try {
                            Verification.compare(atlas, fromCache, fresh);
                        } catch (RuntimeException | LinkageError e) {
                            LOGGER.error("Couldn't compare atlas {} with its cached sprites", atlas, e);
                        }
                        fromCache.regions().values().forEach(sprite -> sprite.contents().close());
                        return fresh;
                    }));
        }
        RECORDING.incrementAndGet();
        CompletableFuture<SpriteLoader.Preparations> fresh;
        try {
            fresh = vanilla(loader, resources, atlas, mipLevel, executor, metadata);
        } catch (RuntimeException | Error e) {
            RECORDING.decrementAndGet();
            throw e;
        }
        return fresh.whenComplete((preparations, error) -> {
            try {
                if (preparations != null) {
                    save(entry, preparations);
                }
            } finally {
                if (RECORDING.decrementAndGet() == 0) {
                    INPUTS.clear();
                }
            }
        });
    }

    /** Vanilla's own {@code loadAndStitch}, which only starts the work, so the flag is cleared at once. */
    private static CompletableFuture<SpriteLoader.Preparations> vanilla(SpriteLoader loader, ResourceManager resources, Identifier atlas,
                                                                       int mipLevel, Executor executor, Set<MetadataSectionType<?>> metadata) {
        VANILLA.set(Boolean.TRUE);
        try {
            return loader.loadAndStitch(resources, atlas, mipLevel, executor, metadata);
        } finally {
            VANILLA.remove();
        }
    }

    /** Where this atlas's entry for these packs goes, or null if the packs can't be fingerprinted. */
    private static Entry entry(ResourceManager resources, Identifier atlas, Set<MetadataSectionType<?>> metadata) {
        try {
            String packs = PackFingerprints.of(resources);
            if (packs == null) {
                LOGGER.debug("Not caching atlas {}: a resource pack is of a kind Quench can't fingerprint", atlas);
                return null;
            }
            StringBuilder inputs = new StringBuilder("Quench atlas cache ").append(AtlasCacheFile.VERSION).append('\n')
                    .append(SharedConstants.getCurrentVersion().name()).append('\n')
                    .append(atlas).append('\n');
            Set<String> sections = new TreeSet<>();
            metadata.forEach(type -> sections.add(type.name()));
            inputs.append(sections).append('\n');
            Mods.all().forEach(mod -> inputs.append(mod.id()).append(' ').append(mod.version()).append('\n'));
            inputs.append(packs);
            String key = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(inputs.toString().getBytes(StandardCharsets.UTF_8)));
            return new Entry(atlas, folder().resolve(prefix(atlas) + key.substring(0, 24) + SUFFIX), key);
        } catch (NoSuchAlgorithmException | RuntimeException e) {
            LOGGER.warn("Couldn't work out the cache key for atlas {}; building it as usual", atlas, e);
            return null;
        }
    }

    /**
     * The sprites from an atlas's cache entry, in the order they were saved, made a batch at a
     * time on the loading threads as vanilla loads them; null if there isn't a usable entry.
     */
    private static CompletableFuture<List<SpriteContents>> read(Entry entry, Set<MetadataSectionType<?>> metadata, Executor executor) {
        if (!Files.isRegularFile(entry.file())) {
            return CompletableFuture.completedFuture(null);
        }
        long start = System.nanoTime();
        AtlasCacheFile file;
        try {
            file = AtlasCacheFile.read(entry.file(), entry.key());
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Couldn't read the cached sprites for atlas {}; building it as usual", entry.atlas(), e);
            return CompletableFuture.completedFuture(null);
        }
        if (file == null) {
            return CompletableFuture.completedFuture(null);
        }
        Map<String, MetadataSectionType<?>> sections = new LinkedHashMap<>();
        metadata.forEach(type -> sections.put(type.name(), type));
        List<CompletableFuture<List<SpriteContents>>> batches = new ArrayList<>();
        for (int from = 0; from < file.sprites().size(); from += BATCH) {
            List<AtlasCacheFile.Sprite> batch = file.sprites().subList(from, Math.min(file.sprites().size(), from + BATCH));
            batches.add(CompletableFuture.supplyAsync(() -> make(file, batch, sections), executor));
        }
        return CompletableFuture.allOf(batches.toArray(CompletableFuture[]::new)).handle((done, error) -> {
            List<SpriteContents> sprites = new ArrayList<>(file.sprites().size());
            for (CompletableFuture<List<SpriteContents>> batch : batches) {
                if (!batch.isCompletedExceptionally()) {
                    sprites.addAll(batch.join());
                }
            }
            if (error != null) {
                LOGGER.warn("Couldn't read the cached sprites for atlas {}; building it as usual", entry.atlas(), error);
                sprites.forEach(SpriteContents::close);
                return null;
            }
            LOGGER.debug("Read {} sprites of atlas {} from the cache in {} ms", sprites.size(), entry.atlas(), (System.nanoTime() - start) / 1_000_000);
            return sprites;
        });
    }

    /** One batch of sprites from a cache file, made with the same constructor vanilla's loaders use. */
    private static List<SpriteContents> make(AtlasCacheFile file, List<AtlasCacheFile.Sprite> batch, Map<String, MetadataSectionType<?>> sections) {
        List<SpriteContents> sprites = new ArrayList<>(batch.size());
        FROM_CACHE.set(Boolean.TRUE);
        try {
            for (AtlasCacheFile.Sprite sprite : batch) {
                NativeImage image = new NativeImage(NativeImage.Format.valueOf(sprite.format()), sprite.width(), sprite.height(), false);
                try {
                    MemoryUtil.memByteBuffer(image.getPointer(), sprite.length()).put(file.data(), sprite.offset(), sprite.length());
                    List<MetadataSectionType.WithValue<?>> extra = new ArrayList<>();
                    for (Map.Entry<String, String> section : sprite.extra().entrySet()) {
                        MetadataSectionType<?> type = sections.get(section.getKey());
                        if (type == null) {
                            throw new IllegalStateException("the atlas no longer reads metadata section " + section.getKey());
                        }
                        extra.add(withValue(type, section.getValue()));
                    }
                    sprites.add(new SpriteContents(Identifier.parse(sprite.name()), new FrameSize(sprite.frameWidth(), sprite.frameHeight()), image,
                            decode(AnimationMetadataSection.CODEC, sprite.animation()), extra, decode(TextureMetadataSection.CODEC, sprite.texture())));
                } catch (RuntimeException e) {
                    image.close();
                    throw e;
                }
            }
            return sprites;
        } catch (RuntimeException e) {
            sprites.forEach(SpriteContents::close);
            throw e;
        } finally {
            FROM_CACHE.remove();
        }
    }

    /** Writes an atlas's sprites to its entry, off the thread that's loading, if every sprite was recorded. */
    private static void save(Entry entry, SpriteLoader.Preparations preparations) {
        List<AtlasCacheFile.NewSprite> sprites = new ArrayList<>();
        try {
            for (TextureAtlasSprite sprite : preparations.regions().values()) {
                Inputs inputs = INPUTS.remove(sprite.contents());
                if (inputs == null) {
                    LOGGER.debug("Not caching atlas {}: sprite {} wasn't recorded", entry.atlas(), sprite.contents().name());
                    return;
                }
                Map<String, String> extra = new LinkedHashMap<>();
                for (MetadataSectionType.WithValue<?> section : inputs.extra()) {
                    extra.put(section.type().name(), encode(section));
                }
                sprites.add(new AtlasCacheFile.NewSprite(inputs.name().toString(), inputs.frameSize().width(), inputs.frameSize().height(),
                        inputs.format().name(), inputs.width(), inputs.height(), encode(AnimationMetadataSection.CODEC, inputs.animation()),
                        encode(TextureMetadataSection.CODEC, inputs.texture()), extra, inputs.pixels()));
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Couldn't cache atlas {}", entry.atlas(), e);
            return;
        }
        sprites.sort(Comparator.comparing(AtlasCacheFile.NewSprite::name));
        CompletableFuture.runAsync(() -> {
            try {
                AtlasCacheFile.write(entry.file(), entry.key(), sprites);
                prune(entry);
                LOGGER.debug("Cached {} sprites of atlas {}", sprites.size(), entry.atlas());
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("Couldn't cache atlas {}", entry.atlas(), e);
            }
        }, Util.ioPool());
    }

    /** Deletes this atlas's older entries beyond the newest few. */
    private static void prune(Entry entry) throws IOException {
        List<Path> entries = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(entry.file().getParent(), prefix(entry.atlas()) + "*" + SUFFIX)) {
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
            if (!old.equals(entry.file())) {
                Files.deleteIfExists(old);
            }
        }
    }

    private static Path folder() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve(".quench").resolve("cache").resolve("atlases");
    }

    /** "minecraft_blocks-", so an atlas's entries can be found by name. */
    private static String prefix(Identifier atlas) {
        return (atlas.getNamespace() + "_" + atlas.getPath()).replaceAll("[^a-z0-9_.-]", "_") + "-";
    }

    private static byte[] pixels(NativeImage image) {
        int size = image.getWidth() * image.getHeight() * image.format().components();
        byte[] pixels = new byte[size];
        MemoryUtil.memByteBuffer(image.getPointer(), size).get(pixels);
        return pixels;
    }

    private static <T> String encode(Codec<T> codec, Optional<T> value) {
        return value.map(v -> codec.encodeStart(JsonOps.INSTANCE, v).getOrThrow().toString()).orElse("");
    }

    private static <T> String encode(MetadataSectionType.WithValue<T> section) {
        return section.type().codec().encodeStart(JsonOps.INSTANCE, section.value()).getOrThrow().toString();
    }

    private static <T> Optional<T> decode(Codec<T> codec, String json) {
        return json.isEmpty() ? Optional.empty() : Optional.of(codec.parse(JsonOps.INSTANCE, JsonParser.parseString(json)).getOrThrow());
    }

    private static <T> MetadataSectionType.WithValue<T> withValue(MetadataSectionType<T> type, String json) {
        return type.withValue(type.codec().parse(JsonOps.INSTANCE, JsonParser.parseString(json)).getOrThrow());
    }

    /** Vanilla's private {@code SpriteLoader.stitch}, which lays sprites out and makes their mipmaps. */
    private static final class Stitching {
        static final MethodHandle HANDLE = find();

        private static MethodHandle find() {
            try {
                return MethodHandles.privateLookupIn(SpriteLoader.class, MethodHandles.lookup()).findVirtual(SpriteLoader.class, "stitch",
                        MethodType.methodType(SpriteLoader.Preparations.class, List.class, int.class, Executor.class));
            } catch (ReflectiveOperationException | RuntimeException e) {
                LOGGER.warn("Minecraft's SpriteLoader.stitch isn't there, so the atlas cache is off", e);
                return null;
            }
        }

        static SpriteLoader.Preparations stitch(SpriteLoader loader, List<SpriteContents> sprites, int mipLevel, Executor executor) {
            try {
                return (SpriteLoader.Preparations) HANDLE.invokeExact(loader, sprites, mipLevel, executor);
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** Compares an atlas built from the cache with vanilla's, sprite by sprite and mip level by mip level. */
    private static final class Verification {
        private static final Field MIP_LEVELS = field();

        private static Field field() {
            try {
                Field field = SpriteContents.class.getDeclaredField("byMipLevel");
                field.setAccessible(true);
                return field;
            } catch (ReflectiveOperationException | RuntimeException e) {
                throw new IllegalStateException("Minecraft's SpriteContents.byMipLevel isn't there to compare", e);
            }
        }

        static void compare(Identifier atlas, SpriteLoader.Preparations cached, SpriteLoader.Preparations fresh) {
            List<String> differences = new ArrayList<>();
            if (cached.width() != fresh.width() || cached.height() != fresh.height() || cached.mipLevel() != fresh.mipLevel()) {
                differences.add("size " + cached.width() + "x" + cached.height() + " mip " + cached.mipLevel()
                        + " vs " + fresh.width() + "x" + fresh.height() + " mip " + fresh.mipLevel());
            }
            if (!cached.regions().keySet().equals(fresh.regions().keySet())) {
                differences.add("sprites " + cached.regions().size() + " vs " + fresh.regions().size());
            }
            int levels = 0;
            for (Map.Entry<Identifier, TextureAtlasSprite> entry : fresh.regions().entrySet()) {
                TextureAtlasSprite mine = cached.regions().get(entry.getKey());
                TextureAtlasSprite theirs = entry.getValue();
                if (mine == null) {
                    continue;
                }
                if (mine.getX() != theirs.getX() || mine.getY() != theirs.getY()
                        || mine.contents().width() != theirs.contents().width() || mine.contents().height() != theirs.contents().height()
                        || mine.contents().isAnimated() != theirs.contents().isAnimated()) {
                    differences.add(entry.getKey() + " placed or sized differently");
                    continue;
                }
                NativeImage[] mineLevels = levels(mine.contents());
                NativeImage[] theirLevels = levels(theirs.contents());
                if (mineLevels.length != theirLevels.length) {
                    differences.add(entry.getKey() + " has " + mineLevels.length + " mip levels vs " + theirLevels.length);
                    continue;
                }
                for (int level = 0; level < mineLevels.length; level++) {
                    levels++;
                    if (!samePixels(mineLevels[level], theirLevels[level])) {
                        differences.add(entry.getKey() + " differs at mip level " + level);
                    }
                }
            }
            if (differences.isEmpty()) {
                LOGGER.info("Atlas {}: the cached sprites match vanilla's, pixel for pixel: {} sprites, {} images, {}x{} with {} mip levels",
                        atlas, fresh.regions().size(), levels, fresh.width(), fresh.height(), fresh.mipLevel());
            } else {
                LOGGER.error("Atlas {}: the cached sprites differ from vanilla's in {} ways, such as {}",
                        atlas, differences.size(), differences.subList(0, Math.min(5, differences.size())));
            }
        }

        private static NativeImage[] levels(SpriteContents contents) {
            try {
                return (NativeImage[]) MIP_LEVELS.get(contents);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }

        private static boolean samePixels(NativeImage a, NativeImage b) {
            if (a.format() != b.format() || a.getWidth() != b.getWidth() || a.getHeight() != b.getHeight()) {
                return false;
            }
            int size = a.getWidth() * a.getHeight() * a.format().components();
            ByteBuffer first = MemoryUtil.memByteBuffer(a.getPointer(), size);
            ByteBuffer second = MemoryUtil.memByteBuffer(b.getPointer(), size);
            return first.equals(second);
        }
    }
}
