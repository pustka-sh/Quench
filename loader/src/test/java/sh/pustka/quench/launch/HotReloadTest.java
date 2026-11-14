package sh.pustka.quench.launch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import javax.tools.ToolProvider;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Hot reload against a mod being developed: its classes come from a folder, never the transform
 * cache, and a rebuilt class swaps into the running loader. The test JVM runs with Quench as a
 * Java agent, as Tongs' dev runs do; it's a plain JVM, so only method bodies can change.
 */
class HotReloadTest {
    private static final String GREETER = "com.example.dev.Greeter";

    /** Compiles one version of the dev mod's class into its classes folder. */
    private static void compile(Path classes, String body) throws Exception {
        Path source = Files.createTempDirectory("hot-reload-source").resolve("com/example/dev/Greeter.java");
        Files.createDirectories(source.getParent());
        Files.writeString(source, "package com.example.dev;\npublic class Greeter {\n" + body + "\n}\n");
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        int code = ToolProvider.getSystemJavaCompiler().run(null, null, new PrintStream(errors, true, StandardCharsets.UTF_8),
                "-d", classes.toString(), "--release", "25", source.toString());
        assertEquals(0, code, errors::toString);
    }

    private static Object greet(GameClassLoader loader) throws Exception {
        return loader.loadClass(GREETER).getMethod("greet").invoke(null);
    }

    @Test
    void aRebuiltMethodBodySwapsIntoTheRunningGame(@TempDir Path temp) throws Exception {
        Path classes = Files.createDirectories(temp.resolve("classes"));
        compile(classes, "public static String greet() { return \"before\"; }");
        URL fakeGame = Path.of(System.getProperty("quench.test.fakeGame")).toUri().toURL();
        assertNotNull(HotReload.instrumentation(), "the test JVM runs with Quench as a Java agent");

        try (GameClassLoader loader = new GameClassLoader(new URL[] {fakeGame, classes.toUri().toURL()}, HotReloadTest.class.getClassLoader(),
                List.of(), TransformCache.disabled(), false, List.of(classes))) {
            HotReload reload = new HotReload(loader, HotReload.instrumentation(), "client", List.of(classes), Set.of("quench.mod.json"));
            assertEquals("before", greet(loader));
            assertEquals("[]", reload.reload().getAsJsonArray("swapped").toString(), "nothing changed yet");

            compile(classes, "public static String greet() { return \"after\"; }");
            JsonObject report = reload.reload();

            assertEquals("[\"" + GREETER + "\"]", report.getAsJsonArray("swapped").toString(), report::toString);
            assertEquals("after", greet(loader));
            assertEquals("[]", reload.reload().getAsJsonArray("swapped").toString(), "a swapped class only counts as changed again when it changes again");
        }
    }

    @Test
    void aChangeThisJvmCantTakeChangesNothingAndSaysWhy(@TempDir Path temp) throws Exception {
        Path classes = Files.createDirectories(temp.resolve("classes"));
        compile(classes, "public static String greet() { return \"before\"; }");
        URL fakeGame = Path.of(System.getProperty("quench.test.fakeGame")).toUri().toURL();

        try (GameClassLoader loader = new GameClassLoader(new URL[] {fakeGame, classes.toUri().toURL()}, HotReloadTest.class.getClassLoader(),
                List.of(), TransformCache.disabled(), false, List.of(classes))) {
            HotReload reload = new HotReload(loader, HotReload.instrumentation(), "client", List.of(classes), Set.of());
            assertEquals("before", greet(loader));

            compile(classes, "public static String greet() { return helper(); }\nprivate static String helper() { return \"after\"; }");
            JsonObject report = reload.reload();

            assertEquals("[]", report.getAsJsonArray("swapped").toString(), report::toString);
            String problems = report.getAsJsonArray("problems").toString();
            assertTrue(problems.contains(GREETER + " adds the method helper()Ljava/lang/String;"), problems);
            assertTrue(report.getAsJsonArray("notes").toString().contains("JetBrains Runtime"), report::toString);
            assertEquals("before", greet(loader), "the JVM swaps all or nothing, so the old code still runs");
        }
    }

    @Test
    void devClassesAreNeverServedFromTheCache(@TempDir Path temp) throws Exception {
        Path classes = Files.createDirectories(temp.resolve("classes"));
        compile(classes, "public static String greet() { return \"fresh\"; }");
        URL fakeGame = Path.of(System.getProperty("quench.test.fakeGame")).toUri().toURL();
        TransformCache cache = TransformCache.open(temp.resolve("cache"), "test");

        try (GameClassLoader loader = new GameClassLoader(new URL[] {fakeGame, classes.toUri().toURL()}, HotReloadTest.class.getClassLoader(),
                List.of(), cache, false, List.of(classes))) {
            assertEquals("fresh", greet(loader));
            // Only the game's own classes are noted for the cache
            loader.loadClass("net.minecraft.WorldVersion");
        }
        cache.save();
        TransformCache reopened = TransformCache.open(temp.resolve("cache"), "test");
        assertEquals(null, reopened.get(GREETER), "the dev mod's classes aren't cached");
        assertNotNull(reopened.get("net.minecraft.WorldVersion"));
    }

    @Test
    void structuralChangesAreNamed(@TempDir Path temp) throws Exception {
        Path before = Files.createDirectories(temp.resolve("before"));
        Path after = Files.createDirectories(temp.resolve("after"));
        compile(before, "int count;\npublic static String greet() { return \"a\"; }\npublic void old() { }");
        compile(after, "long count;\npublic static String greet() { Runnable r = () -> { }; r.run(); return \"b\"; }");

        List<String> changes = HotReload.structuralChanges(
                Files.readAllBytes(before.resolve("com/example/dev/Greeter.class")), Files.readAllBytes(after.resolve("com/example/dev/Greeter.class")));

        assertTrue(changes.contains("adds the method lambda$greet$0()V, a lambda's body"), changes::toString);
        assertTrue(changes.contains("removes the method old()V"), changes::toString);
        assertTrue(changes.contains("adds the field count:J"), changes::toString);
        assertTrue(changes.contains("removes the field count:I"), changes::toString);
    }
}
