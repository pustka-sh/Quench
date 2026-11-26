package sh.pustka.quench.launch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import sh.pustka.quench.launch.mod.ModLoadingException;

/** A mod in the mods folder is found, checked, loaded by the game class loader, and its entrypoints run. */
class ModLoadingTest {
    private static Path fakeGame;
    private static Path fakeMod;

    @TempDir
    Path gameDirectory;

    @BeforeAll
    static void locateJars() {
        fakeGame = Path.of(System.getProperty("quench.test.fakeGame"));
        fakeMod = Path.of(System.getProperty("quench.test.fakeMod"));
    }

    @BeforeEach
    void clearProperties() {
        for (String key : List.of("fake.mod.main", "fake.mod.client", "fake.mod.listener", "fake.mod.sawContents", "fake.mod.beforeFreeze",
                "fake.registries.created", "fake.registries.frozen", "fake.bootstrap.ran", "fake.main.loader")) {
            System.clearProperty(key);
        }
    }

    private interface WhileRunning {
        void check(GameClassLoader game) throws Exception;
    }

    private void launch() throws Throwable {
        launch(game -> { });
    }

    /** Launches the fake game, then runs the check against the game class loader before closing it. */
    private void launch(WhileRunning whileRunning) throws Throwable {
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        try (URLClassLoader classpath = new URLClassLoader(new URL[] {fakeGame.toUri().toURL()}, null)) {
            Launch.run("client", "net.minecraft.client.main.Main", GamePatches.client(),
                    new String[] {"--gameDir", gameDirectory.toString()}, classpath);
            if (Thread.currentThread().getContextClassLoader() instanceof GameClassLoader game) {
                whileRunning.check(game);
            }
        } finally {
            // Launch leaves its loader as the context loader; close it so Windows lets the temp folder go
            if (Thread.currentThread().getContextClassLoader() instanceof GameClassLoader game) {
                game.close();
            }
            Thread.currentThread().setContextClassLoader(previous);
        }
    }

    @Test
    void modsFolderModRunsItsEntrypointsAfterBootstrap() throws Throwable {
        Files.createDirectories(gameDirectory.resolve("mods"));
        Files.copy(fakeMod, gameDirectory.resolve("mods").resolve("fake-mod.jar"));

        launch(game -> {
            // Quench's window title patch runs first, then the mod's Mixin on top of it
            Object minecraft = game.loadClass("net.minecraft.client.Minecraft").getConstructor().newInstance();
            assertEquals("Minecraft 1.0-test (Quench dev) + mixin", minecraft.getClass().getMethod("title").invoke(minecraft));

            // The listener from the mod's index was bound as its main entrypoint ran, and fires
            Class<?> serverHooks = game.loadClass("sh.pustka.quench.impl.event.ServerHooks");
            serverHooks.getMethod("starting", game.loadClass("net.minecraft.server.MinecraftServer")).invoke(null, (Object) null);
            assertEquals("quench-game", System.getProperty("fake.mod.listener"), "the listener's class comes from the game class loader");
        });

        assertEquals("quench-game", System.getProperty("fake.mod.main"), "the mod's classes come from the game class loader");
        assertEquals("true", System.getProperty("fake.mod.sawContents"), "main entrypoints run once vanilla's registry contents exist");
        assertEquals("true", System.getProperty("fake.mod.beforeFreeze"), "main entrypoints run before the registries freeze, so mods can register");
        assertEquals("after-main=true", System.getProperty("fake.mod.client"), "client entrypoints run after main ones");
        assertEquals("true", System.getProperty("fake.bootstrap.ran"));
        assertEquals("quench-game", System.getProperty("fake.main.loader"));
    }

    @Test
    void brokenDependenciesStopTheLaunchWithEveryProblem() throws Exception {
        Path needy = Files.createDirectories(gameDirectory.resolve("mods")).resolve("needy.jar");
        writeModJar(needy, """
                {"schema": 1, "id": "needy", "name": "Needy Mod", "version": "1.0.0",
                 "depends": {"minecraft": "99.x", "lib": "*"}}""");

        ModLoadingException e = assertThrows(ModLoadingException.class, this::launch);
        assertEquals(List.of("Needy Mod needs Minecraft 99.x; you have 1.0-test",
                "Needy Mod needs the mod \"lib\", which isn't installed"), e.problems());
        assertEquals(null, System.getProperty("fake.main.loader"), "the game never started");
    }

    @Test
    void entrypointCrashesNameTheMod() throws Exception {
        URL loaderClasses = Launch.class.getProtectionDomain().getCodeSource().getLocation();
        try (GameClassLoader loader = new GameClassLoader(new URL[] {fakeGame.toUri().toURL(), loaderClasses, fakeMod.toUri().toURL()},
                ModLoadingTest.class.getClassLoader(), GamePatches.client())) {
            loader.loadClass("sh.pustka.quench.impl.Mods").getMethod("init", String.class, List.class).invoke(null, "client", List.of(
                    Map.of("id", "crashy", "name", "Crashy Mod", "version", "1.0.0",
                            "entrypoints", Map.of("main", List.of("com.example.fakemod.CrashingMod")))));

            InvocationTargetException e = assertThrows(InvocationTargetException.class,
                    () -> loader.loadClass("net.minecraft.server.Bootstrap").getMethod("bootStrap").invoke(null));
            String message = e.getCause().getMessage();
            assertTrue(message.contains("Crashy Mod (crashy) crashed in its main entrypoint com.example.fakemod.CrashingMod"), message);
            assertEquals("boom", e.getCause().getCause().getMessage());
        }
    }

    private static void writeModJar(Path jar, String metadata) throws Exception {
        try (var out = new java.util.zip.ZipOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new java.util.zip.ZipEntry("quench.mod.json"));
            out.write(metadata.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.closeEntry();
        }
    }
}
