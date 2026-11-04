package sh.pustka.quench.launch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The cache must make warm loads skip patching, and must never serve bytes from another setup. */
class TransformCacheTest {
    private static final String MINECRAFT = "net.minecraft.client.Minecraft";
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
        assertInstanceOf(TransformCache.Patched.class, warm.get(MINECRAFT));
        assertEquals("MINECRAFT 1.0-TEST", title(warm, patch, false));
        assertEquals(1, runs.get(), "a cached class must not be patched again");
    }

    @Test
    void classesThePatchesLeftAloneAreRemembered() throws Exception {
        AtomicInteger runs = new AtomicInteger();
        ClassPatch patch = neverApplies(runs);

        TransformCache cold = TransformCache.open(root, "key");
        assertEquals("Minecraft 1.0-test", title(cold, patch, false));
        cold.save();

        TransformCache warm = TransformCache.open(root, "key");
        assertInstanceOf(TransformCache.Unchanged.class, warm.get(MINECRAFT));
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
        assertInstanceOf(TransformCache.Patched.class, TransformCache.open(root, "key").get(MINECRAFT));
    }
}
