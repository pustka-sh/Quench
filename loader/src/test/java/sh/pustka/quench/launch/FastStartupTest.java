package sh.pustka.quench.launch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URL;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Vanilla's startup work moves off the main thread, or is reused, and still gives vanilla's results. */
class FastStartupTest {
    private static URL fakeGame;
    private static URL loaderClasses;

    @BeforeAll
    static void locateJars() throws Exception {
        fakeGame = Path.of(System.getProperty("quench.test.fakeGame")).toUri().toURL();
        loaderClasses = Launch.class.getProtectionDomain().getCodeSource().getLocation();
    }

    @BeforeEach
    void clearProperties() {
        for (String key : List.of("fake.libraries.thread", "fake.libraries.loaded", "fake.crash.preload.thread",
                "fake.crash.preload.fromQuench", "fake.clientBootstrap.librariesLoaded")) {
            System.clearProperty(key);
        }
        System.setProperty("quench.version", "test");
    }

    private static GameClassLoader loader(List<ClassPatch> patches) {
        return new GameClassLoader(new URL[] {fakeGame, loaderClasses}, FastStartupTest.class.getClassLoader(), patches);
    }

    @Test
    void clientLoadsNativeLibrariesWhileTheMainThreadBootstraps() throws Exception {
        try (GameClassLoader loader = loader(GamePatches.client())) {
            loader.loadClass("net.minecraft.client.main.Main").getMethod("main", String[].class).invoke(null, (Object) new String[0]);

            assertEquals("Quench native libraries", System.getProperty("fake.libraries.thread"));
            assertEquals("true", System.getProperty("fake.clientBootstrap.librariesLoaded"), "ClientBootstrap waits for the libraries");
            assertEquals("Quench crash report preload", awaitProperty("fake.crash.preload.thread"));
            // Quench's crash blame would read its code on the throwaway report's stack as a crash in Quench
            assertEquals("false", System.getProperty("fake.crash.preload.fromQuench"));
        }
    }

    @Test
    void serverPreloadsCrashReportsOffTheMainThread() throws Exception {
        try (GameClassLoader loader = loader(GamePatches.server())) {
            loader.loadClass("net.minecraft.server.Main").getMethod("main", String[].class).invoke(null, (Object) new String[0]);

            assertEquals("Quench crash report preload", awaitProperty("fake.crash.preload.thread"));
            assertEquals("false", System.getProperty("fake.crash.preload.fromQuench"));
        }
    }

    @Test
    void supportChecksAreReusedOnlyWhileBlockCachesAreBuilt() throws Exception {
        try (GameClassLoader loader = loader(GamePatches.server())) {
            Class<?> shape = loader.loadClass("net.minecraft.world.phys.shapes.VoxelShape");
            Class<?> blockState = loader.loadClass("net.minecraft.world.level.block.state.BlockState");
            Class<?> direction = loader.loadClass("net.minecraft.core.Direction");
            Class<?> supportType = loader.loadClass("net.minecraft.world.level.block.SupportType");
            Field joins = loader.loadClass("net.minecraft.world.phys.shapes.Shapes").getField("joins");
            Method isSupporting = supportType.getMethod("isSupporting", blockState,
                    loader.loadClass("net.minecraft.world.level.BlockGetter"), loader.loadClass("net.minecraft.core.BlockPos"), direction);
            Object state = blockState.getConstructor(shape).newInstance(shape.getConstructor().newInstance());
            Object up = direction.getEnumConstants()[1];

            // Many states with the same shape: full, center and rigid support, five times over
            Runnable checks = () -> {
                for (int i = 0; i < 5; i++) {
                    for (Object type : supportType.getEnumConstants()) {
                        try {
                            assertTrue((boolean) isSupporting.invoke(type, state, null, null, up));
                        } catch (ReflectiveOperationException e) {
                            throw new IllegalStateException(e);
                        }
                    }
                }
            };
            loader.loadClass("net.minecraft.world.level.block.state.SolidDebugger").getMethod("runAndDump", Runnable.class).invoke(null, checks);
            assertEquals(2, joins.getInt(null), "checked once for center and once for rigid, however many states share the shape");

            checks.run();
            assertEquals(12, joins.getInt(null), "outside the loop building the caches, every check is made");
        }
    }

    @Test
    void loadingScreenFadesOutFromLaterInItsFade() throws Exception {
        try (GameClassLoader loader = loader(GamePatches.client())) {
            Class<?> overlayClass = loader.loadClass("net.minecraft.client.gui.screens.LoadingOverlay");
            Object overlay = overlayClass.getConstructor().newInstance();
            long now = (long) loader.loadClass("net.minecraft.util.Util").getMethod("getMillis").invoke(null);
            overlayClass.getMethod("tick").invoke(overlay);

            // The default, short: the fade-out's clock starts 1.7 s back, leaving 0.3 s of its 2 s
            long started = now - (long) overlayClass.getMethod("fadeOutStart").invoke(overlay);
            assertTrue(Math.abs(started - 1700) < 250, "the fade-out started " + started + " ms ago");
        }
    }

    @Test
    void loadingScreenStillFadesWhenTheClockIsYoung() throws Exception {
        // The client's clock starts near zero, so loading can finish before it reads 1.7 s
        System.setProperty("fake.util.millis", "1000");
        try (GameClassLoader loader = loader(GamePatches.client())) {
            Class<?> overlayClass = loader.loadClass("net.minecraft.client.gui.screens.LoadingOverlay");
            Object overlay = overlayClass.getConstructor().newInstance();
            overlayClass.getMethod("tick").invoke(overlay);

            // The overlay reads a start below zero as a fade that never began, and stays forever
            assertEquals(0L, overlayClass.getMethod("fadeOutStart").invoke(overlay));
        } finally {
            System.clearProperty("fake.util.millis");
        }
    }

    private static String awaitProperty(String key) throws InterruptedException {
        for (int i = 0; i < 100 && System.getProperty(key) == null; i++) {
            Thread.sleep(50);
        }
        return System.getProperty(key);
    }
}
