package sh.pustka.quench.launch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Chunk palettes' threading checks work without their two lock objects, and still fail as vanilla's do. */
class LightLocksTest {
    private static URL fakeGame;
    private static URL loaderClasses;

    @BeforeAll
    static void locateJars() throws Exception {
        fakeGame = Path.of(System.getProperty("quench.test.fakeGame")).toUri().toURL();
        loaderClasses = Launch.class.getProtectionDomain().getCodeSource().getLocation();
    }

    @BeforeEach
    void setVersion() {
        System.setProperty("quench.version", "test");
    }

    @AfterEach
    void clearSwitch() {
        System.clearProperty("quench.lightLocks");
    }

    private static GameClassLoader loader() {
        return new GameClassLoader(new URL[] {fakeGame, loaderClasses}, LightLocksTest.class.getClassLoader(), GamePatches.server());
    }

    /** A fresh detector from the game's class, with its checks. */
    private record Detector(Object instance, Method lockMethod, Method unlockMethod, Class<?> type) {
        static Detector make(ClassLoader loader) throws Exception {
            Class<?> type = loader.loadClass("net.minecraft.util.ThreadingDetector");
            return new Detector(type.getConstructor(String.class).newInstance("PalettedContainer"),
                    type.getMethod("checkAndLock"), type.getMethod("checkAndUnlock"), type);
        }

        Object field(String name) throws ReflectiveOperationException {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(instance);
        }

        void lock() throws Exception {
            call(lockMethod);
        }

        void unlock() throws Exception {
            call(unlockMethod);
        }

        private void call(Method method) throws Exception {
            try {
                method.invoke(instance);
            } catch (InvocationTargetException e) {
                throw e.getCause() instanceof Exception cause ? cause : e;
            }
        }
    }

    @Test
    void detectorsHaveNoLockObjects() throws Exception {
        try (GameClassLoader loader = loader()) {
            Detector detector = Detector.make(loader);

            assertNull(detector.field("lock"));
            assertNull(detector.field("stackTraceLock"));
            assertEquals(0, detector.field("quenchState"));
            assertEquals("PalettedContainer", detector.field("name"), "the constructor's own work stays");
        }
    }

    @Test
    void palettesCanBeTakenInTurnByAnyThread() throws Exception {
        try (GameClassLoader loader = loader()) {
            Detector detector = Detector.make(loader);
            for (int i = 0; i < 3; i++) {
                detector.lock();
                detector.unlock();
            }
            CompletableFuture.runAsync(() -> {
                try {
                    detector.lock();
                    detector.unlock();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }).get(5, TimeUnit.SECONDS);
            detector.lock();
            detector.unlock();
            assertEquals(0, detector.field("quenchState"));
        }
    }

    @Test
    void secondThreadFailsBothWithTheReportLikeVanilla() throws Exception {
        try (GameClassLoader loader = loader()) {
            String patched = contend(Detector.make(loader));
            System.setProperty("quench.lightLocks", "false");
            try (GameClassLoader vanillaLoader = loader()) {
                Detector vanilla = Detector.make(vanillaLoader);
                assertNotNull(vanilla.field("lock"), "with the switch off the detector is vanilla's");
                assertEquals(contend(vanilla), patched);
            }
        }
    }

    /**
     * Holds the palette on this thread while another takes it, then releases it: both threads
     * must fail with the same report, naming both of them. Returns the report's message.
     */
    private static String contend(Detector detector) throws Exception {
        detector.lock();
        Thread[] second = new Thread[1];
        CompletableFuture<Exception> secondResult = new CompletableFuture<>();
        second[0] = Thread.ofPlatform().name("second").start(() -> {
            try {
                detector.lock();
                secondResult.complete(null);
            } catch (Exception e) {
                secondResult.complete(e);
            }
        });
        // Wait until the second thread is recorded and waiting for this one
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (detector.field("threadThatFailedToAcquire") != second[0] || second[0].getState() != Thread.State.WAITING) {
            assertTrue(System.nanoTime() < deadline, "the second thread never waited for the palette");
            Thread.onSpinWait();
        }

        Exception first = assertThrows(Exception.class, detector::unlock);
        Exception fromSecond = secondResult.get(5, TimeUnit.SECONDS);
        assertInstanceOf(loaderOf(detector).loadClass("net.minecraft.ReportedException"), first);
        assertSame(first, fromSecond, "both threads fail with the one report");
        assertEquals("Accessing PalettedContainer from multiple threads: " + Thread.currentThread().getName() + " and second", first.getMessage());
        return first.getMessage();
    }

    private static ClassLoader loaderOf(Detector detector) {
        return detector.type().getClassLoader();
    }

    @Test
    void theSwitchLeavesVanillasLocks() throws Exception {
        System.setProperty("quench.lightLocks", "false");
        try (GameClassLoader loader = loader()) {
            Detector detector = Detector.make(loader);
            assertNotNull(detector.field("lock"));
            assertNotNull(detector.field("stackTraceLock"));
            assertThrows(NoSuchFieldException.class, () -> detector.field("quenchState"));
        }
    }
}
