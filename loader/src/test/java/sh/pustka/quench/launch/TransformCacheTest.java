package sh.pustka.quench.launch;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The cache must make warm loads skip patching, and must never serve bytes from another setup. */
class TransformCacheTest {
    private static final String MINECRAFT = "net.minecraft.client.Minecraft";
    private static final String WORLD_VERSION = "net.minecraft.WorldVersion";
    private static URL fakeGame;

    @TempDir
    Path root;

    @BeforeAll
    static void locateFakeGame() throws Exception {
        fakeGame = Path.of(System.getProperty("quench.test.fakeGame")).toUri().toURL();
    }

    /** Upper-cases Minecraft.createTitle's result, counting how often it actually runs. */
    private static ClassPatch upperCaseTitle(AtomicInteger runs) {
        return new ClassPatch(MINECRAFT, "upper-case the title", applied -> {
            runs.incrementAndGet();
            return ClassTransform.transformingMethodBodies(m -> m.methodName().equalsString("createTitle"), (code, element) -> {
                if (element instanceof ReturnInstruction ret && ret.opcode() == Opcode.ARETURN) {
                    code.invokevirtual(ConstantDescs.CD_String, "toUpperCase", MethodTypeDesc.of(ConstantDescs.CD_String));
                    applied.run();
                }
                code.with(element);
            });
        });
    }

    /** Targets a method the fake game doesn't have, so it never changes anything. */
    private static ClassPatch neverApplies(AtomicInteger runs) {
        return new ClassPatch(MINECRAFT, "change a missing method", applied -> {
            runs.incrementAndGet();
            return ClassTransform.transformingMethodBodies(m -> m.methodName().equalsString("doesNotExist"), (code, element) -> code.with(element));
        });
    }

    private static String title(TransformCache cache, ClassPatch patch, boolean verify) throws Exception {
        try (GameClassLoader loader = new GameClassLoader(new URL[] {fakeGame}, TransformCacheTest.class.getClassLoader(), List.of(patch), cache, verify)) {
            Object minecraft = loader.loadClass(MINECRAFT).getConstructor().newInstance();
            return (String) minecraft.getClass().getMethod("title").invoke(minecraft);
        }
    }

    @Test
    void warmLoadUsesCachedBytesWithoutPatching() throws Exception {
        AtomicInteger runs = new AtomicInteger();
        ClassPatch patch = upperCaseTitle(runs);

        TransformCache cold = TransformCache.open(root, "key");
        assertEquals("MINECRAFT 1.0-TEST", title(cold, patch, false));
        assertEquals(1, runs.get());
        cold.save();

        TransformCache warm = TransformCache.open(root, "key");
        assertTrue(assertInstanceOf(TransformCache.Stored.class, warm.get(MINECRAFT)).patched());
        assertEquals("MINECRAFT 1.0-TEST", title(warm, patch, false));
        assertEquals(1, runs.get(), "a cached class must not be patched again");
    }

    @Test
    void everyClassIsCachedSoAWarmLoadNeedsNoJar() throws Exception {
        Path jar = Files.copy(Path.of(fakeGame.toURI()), root.resolve("game.jar"));
        URL[] urls = {jar.toUri().toURL()};
        ClassPatch patch = upperCaseTitle(new AtomicInteger());
        TransformCache cold = TransformCache.open(root, "key");
        try (GameClassLoader loader = new GameClassLoader(urls, TransformCacheTest.class.getClassLoader(), List.of(patch), cold, false)) {
            loader.loadClass(WORLD_VERSION);
            assertEquals("MINECRAFT 1.0-TEST", titleOf(loader));
        }
        cold.save();

        // Nothing is left to read: a warm load can only use the cache
        Files.write(jar, new byte[] {1, 2, 3});
        TransformCache warm = TransformCache.open(root, "key");
        TransformCache.Stored worldVersion = assertInstanceOf(TransformCache.Stored.class, warm.get(WORLD_VERSION));
        assertFalse(worldVersion.patched(), "a class no patch targets is cached as it is in its jar");
        assertEquals(urls[0].toString(), worldVersion.source().toString());
        try (GameClassLoader loader = new GameClassLoader(urls, TransformCacheTest.class.getClassLoader(), List.of(patch), warm, false)) {
            assertEquals(WORLD_VERSION, loader.loadClass(WORLD_VERSION).getName());
            assertEquals("MINECRAFT 1.0-TEST", titleOf(loader));
            assertEquals(urls[0], loader.loadClass(WORLD_VERSION).getProtectionDomain().getCodeSource().getLocation());
        }
    }

    @Test
    void classesFromElsewhereAreRememberedToo() throws Exception {
        String api = "sh.pustka.quench.api.ModInitializer";
        TransformCache cold = TransformCache.open(root, "key");
        try (GameClassLoader loader = new GameClassLoader(new URL[] {fakeGame}, TransformCacheTest.class.getClassLoader(), List.of(), cold, false)) {
            assertNotSame(loader, loader.loadClass(api).getClassLoader(), "not in the game's jars, so the parent loads it");
        }
        cold.save();

        TransformCache warm = TransformCache.open(root, "key");
        assertInstanceOf(TransformCache.Elsewhere.class, warm.get(api));
        try (GameClassLoader loader = new GameClassLoader(new URL[] {fakeGame}, TransformCacheTest.class.getClassLoader(), List.of(), warm, false)) {
            assertNotSame(loader, loader.loadClass(api).getClassLoader());
        }
    }

    private static String titleOf(GameClassLoader loader) throws Exception {
        Object minecraft = loader.loadClass(MINECRAFT).getConstructor().newInstance();
        return (String) minecraft.getClass().getMethod("title").invoke(minecraft);
    }

    @Test
    void lookupsFindEveryClassAndNoOthers() throws Exception {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < 5000; i++) {
            names.add("library.Class" + i);
        }
        // "Aa" and "BB" have the same String.hashCode; the last name isn't ASCII
        names.addAll(List.of("library.Aa", "library.BB", "library.Ünïcödé"));
        TransformCache cold = TransformCache.open(root, "key");
        names.forEach(cold::putElsewhere);
        title(cold, upperCaseTitle(new AtomicInteger()), false);
        cold.save();

        TransformCache warm = TransformCache.open(root, "key");
        for (String name : names) {
            assertInstanceOf(TransformCache.Elsewhere.class, warm.get(name), name);
        }
        assertTrue(assertInstanceOf(TransformCache.Stored.class, warm.get(MINECRAFT)).patched());
        for (String missing : List.of("library.Class5000", "library.Ünïcödé2", "library.Unicode", "library.Ab", "")) {
            assertNull(warm.get(missing), missing);
        }
    }

    @Test
    void damagedPackIsIgnored() throws Exception {
        TransformCache cold = TransformCache.open(root, "key");
        title(cold, upperCaseTitle(new AtomicInteger()), false);
        cold.save();
        Path pack = root.resolve("key").resolve("classes.1.pack");
        byte[] bytes = Files.readAllBytes(pack);
        Files.write(pack, Arrays.copyOf(bytes, bytes.length - 1));

        TransformCache warm = TransformCache.open(root, "key");
        assertNull(warm.get(MINECRAFT));
        assertEquals("MINECRAFT 1.0-TEST", title(warm, upperCaseTitle(new AtomicInteger()), false));
    }

    @Test
    void damagedEntriesCountAsMissing() throws Exception {
        TransformCache cold = TransformCache.open(root, "key");
        title(cold, upperCaseTitle(new AtomicInteger()), false);
        cold.save();

        // Point every entry's bytes past the end of the file, leaving the layout intact
        Path pack = root.resolve("key").resolve("classes.1.pack");
        ByteBuffer file = ByteBuffer.wrap(Files.readAllBytes(pack));
        file.position(8);
        int sources = file.getInt();
        for (int i = 0; i < sources; i++) {
            int length = file.getInt();
            file.position(file.position() + length);
        }
        int count = file.getInt();
        int tableSize = file.getInt();
        int entries = file.position() + 8 + 4 * tableSize;
        for (int i = 0; i < count; i++) {
            file.putInt(entries + i * 28 + 24, Integer.MAX_VALUE);
        }
        Files.write(pack, file.array());

        TransformCache warm = TransformCache.open(root, "key");
        assertNull(warm.get(MINECRAFT));
        assertEquals("MINECRAFT 1.0-TEST", title(warm, upperCaseTitle(new AtomicInteger()), false));
        warm.save();
        assertTrue(assertInstanceOf(TransformCache.Stored.class, TransformCache.open(root, "key").get(MINECRAFT)).patched());
    }

    @Test
    void mixinReadsComeFromTheCacheToo() throws Exception {
        Path jar = Files.copy(Path.of(fakeGame.toURI()), root.resolve("game.jar"));
        URL[] urls = {jar.toUri().toURL()};
        ClassPatch patch = upperCaseTitle(new AtomicInteger());
        TransformCache cold = TransformCache.open(root, "key");
        try (GameClassLoader loader = new GameClassLoader(urls, TransformCacheTest.class.getClassLoader(), List.of(patch), cold, false)) {
            assertArrayEquals(jarBytes(WORLD_VERSION), loader.originalBytes(WORLD_VERSION));
            // Read before it's defined: Mixin sees it as it is in its jar, and the cache waits for its patched bytes
            assertArrayEquals(jarBytes(MINECRAFT), loader.originalBytes(MINECRAFT));
            assertEquals("MINECRAFT 1.0-TEST", titleOf(loader));
            assertNotNull(loader.originalBytes("java.lang.Object"), "the parent's classes are found too");
            assertNull(loader.originalBytes("does.not.Exist"));
        }
        cold.save();

        Files.write(jar, new byte[] {1, 2, 3});
        TransformCache warm = TransformCache.open(root, "key");
        assertFalse(assertInstanceOf(TransformCache.Stored.class, warm.get(WORLD_VERSION)).patched(), "a class only read is cached as found");
        assertTrue(assertInstanceOf(TransformCache.Stored.class, warm.get(MINECRAFT)).patched(), "reading never replaces patched bytes");
        assertInstanceOf(TransformCache.Elsewhere.class, warm.get("does.not.Exist"));
        try (GameClassLoader loader = new GameClassLoader(urls, TransformCacheTest.class.getClassLoader(), List.of(patch), warm, false)) {
            assertArrayEquals(jarBytes(WORLD_VERSION), loader.originalBytes(WORLD_VERSION), "served without the jar");
            assertEquals("MINECRAFT 1.0-TEST", titleOf(loader));
        }
    }

    private static byte[] jarBytes(String className) throws Exception {
        try (JarFile jar = new JarFile(Path.of(fakeGame.toURI()).toFile())) {
            return jar.getInputStream(jar.getEntry(className.replace('.', '/') + ".class")).readAllBytes();
        }
    }

    @Test
    void multiReleaseJarsGiveTheSameVersionWarm() throws Exception {
        Path jar = root.resolve("multi-release.jar");
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.MULTI_RELEASE, "true");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar), manifest)) {
            out.putNextEntry(new JarEntry("test/Release.class"));
            out.write(releaseClass("base"));
            out.putNextEntry(new JarEntry("META-INF/versions/9/test/Release.class"));
            out.write(releaseClass("versioned"));
        }
        URL[] urls = {jar.toUri().toURL()};

        TransformCache cold = TransformCache.open(root, "key");
        assertEquals("versioned", release(urls, cold));
        cold.save();
        assertEquals("versioned", release(urls, TransformCache.open(root, "key")), "the cache must hold the version the loader defined");
    }

    /** A class test.Release whose static name() returns the given text. */
    private static byte[] releaseClass(String name) {
        return ClassFile.of().build(ClassDesc.of("test.Release"), cls -> cls
                .withFlags(ClassFile.ACC_PUBLIC)
                .withSuperclass(ConstantDescs.CD_Object)
                .withMethodBody("name", MethodTypeDesc.of(ConstantDescs.CD_String), ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                        code -> code.ldc(name).areturn()));
    }

    private static String release(URL[] urls, TransformCache cache) throws Exception {
        try (GameClassLoader loader = new GameClassLoader(urls, TransformCacheTest.class.getClassLoader(), List.of(), cache, false)) {
            return (String) loader.loadClass("test.Release").getMethod("name").invoke(null);
        }
    }

    @Test
    void classesThePatchesLeftAloneAreRemembered() throws Exception {
        AtomicInteger runs = new AtomicInteger();
        ClassPatch patch = neverApplies(runs);

        TransformCache cold = TransformCache.open(root, "key");
        assertEquals("Minecraft 1.0-test", title(cold, patch, false));
        cold.save();

        TransformCache warm = TransformCache.open(root, "key");
        assertFalse(assertInstanceOf(TransformCache.Stored.class, warm.get(MINECRAFT)).patched());
        assertEquals("Minecraft 1.0-test", title(warm, patch, false));
        assertEquals(1, runs.get(), "an unchanged class must skip its patches on a warm load");
    }

    @Test
    void anotherKeyStartsEmpty() throws Exception {
        TransformCache cache = TransformCache.open(root, "first");
        title(cache, upperCaseTitle(new AtomicInteger()), false);
        cache.save();

        assertNull(TransformCache.open(root, "second").get(MINECRAFT));
    }

    @Test
    void keyChangesWithAnythingThatAffectsPatching() throws IOException {
        Path jar = Files.writeString(root.resolve("game.jar"), "one");
        List<ClassPatch> patches = List.of(upperCaseTitle(new AtomicInteger()));
        String key = TransformCache.key(List.of(jar), patches, false);

        assertEquals(key, TransformCache.key(List.of(jar), patches, false));
        assertNotEquals(key, TransformCache.key(List.of(jar), List.of(neverApplies(new AtomicInteger())), false));
        Files.writeString(jar, "two, longer");
        assertNotEquals(key, TransformCache.key(List.of(jar), patches, false));
    }

    /**
     * Patches to different classes give the same key in any order, but one class's patches in
     * another order don't, since they'd be applied in that order. A Map.copyOf once listed
     * Quench's patches in a new order every launch, so no launch found the last one's cache.
     */
    @Test
    void onlyEachClassesOwnPatchOrderChangesTheKey() throws IOException {
        Path jar = Files.writeString(root.resolve("game.jar"), "one");
        ClassPatch title = upperCaseTitle(new AtomicInteger());
        ClassPatch missing = neverApplies(new AtomicInteger());
        ClassPatch version = new ClassPatch(WORLD_VERSION, "leave the version as it is", applied -> ClassTransform.ACCEPT_ALL);
        String key = TransformCache.key(List.of(jar), List.of(title, version, missing), false);

        assertEquals(key, TransformCache.key(List.of(jar), List.of(version, title, missing), false));
        assertEquals(key, TransformCache.key(List.of(jar), List.of(title, missing, version), false));
        assertNotEquals(key, TransformCache.key(List.of(jar), List.of(missing, version, title), false));
    }

    @Test
    void fullHashNoticesChangesThatKeepSizeAndTime() throws IOException {
        Path jar = Files.writeString(root.resolve("game.jar"), "aaaa");
        FileTime time = Files.getLastModifiedTime(jar);
        String key = TransformCache.key(List.of(jar), List.of(), true);

        Files.writeString(jar, "bbbb");
        Files.setLastModifiedTime(jar, time);
        assertEquals(TransformCache.key(List.of(jar), List.of(), false).length(), key.length());
        assertNotEquals(key, TransformCache.key(List.of(jar), List.of(), true));
    }

    @Test
    void unreadablePackIsIgnored() throws Exception {
        Files.createDirectories(root.resolve("key"));
        Files.writeString(root.resolve("key").resolve("classes.1.pack"), "not a cache");

        TransformCache cache = TransformCache.open(root, "key");
        assertNull(cache.get(MINECRAFT));
        assertEquals("MINECRAFT 1.0-TEST", title(cache, upperCaseTitle(new AtomicInteger()), false));
    }

    @Test
    void onlyTheCurrentAndPreviousKeysAreKept() throws IOException {
        long now = System.currentTimeMillis();
        for (int i = 1; i <= 3; i++) {
            Path old = Files.createDirectories(root.resolve("old" + i));
            Files.setLastModifiedTime(old, FileTime.fromMillis(now - (4 - i) * 60_000L));
        }

        TransformCache.open(root, "current");
        try (Stream<Path> left = Files.list(root)) {
            assertEquals(List.of("current", "old3"), left.map(p -> p.getFileName().toString()).sorted().toList());
        }
    }

    @Test
    void verifyNoticesStaleBytes() throws Exception {
        TransformCache cold = TransformCache.open(root, "key");
        // Cache the unchanged class, then load with a patch that does change it, under the same key
        title(cold, neverApplies(new AtomicInteger()), false);
        cold.save();

        TransformCache warm = TransformCache.open(root, "key");
        assertEquals("Minecraft 1.0-test", title(warm, upperCaseTitle(new AtomicInteger()), false), "without verify the stale entry wins");
        assertEquals("MINECRAFT 1.0-TEST", title(warm, upperCaseTitle(new AtomicInteger()), true), "verify patches again and uses the fresh bytes");
    }

    @Test
    void savesGetNewFileNamesInsteadOfReplacingTheMappedOne() throws Exception {
        TransformCache first = TransformCache.open(root, "key");
        title(first, neverApplies(new AtomicInteger()), false);
        first.save();

        TransformCache second = TransformCache.open(root, "key");
        title(second, upperCaseTitle(new AtomicInteger()), true);
        second.save();

        try (Stream<Path> files = Files.list(root.resolve("key"))) {
            assertTrue(files.anyMatch(p -> p.getFileName().toString().equals("classes.2.pack")));
        }
        assertTrue(assertInstanceOf(TransformCache.Stored.class, TransformCache.open(root, "key").get(MINECRAFT)).patched());
    }
}
