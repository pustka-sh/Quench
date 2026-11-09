package sh.pustka.quench.impl;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import net.minecraft.CrashReport;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Startup work vanilla does on the main thread that can happen elsewhere, or once instead of many
 * times, called from patched vanilla code on the client and the server. Vanilla's results stay
 * the same; only where and how often they're worked out changes. {@code -Dquench.fastStartup=false}
 * turns it all off.
 */
public final class FastStartup {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    /** What the crash report warm-up waits for first: on the client, the native libraries. */
    private static volatile CompletableFuture<?> beforePreload = CompletableFuture.completedFuture(null);
    /** Support checks already made while the block state caches are built, or null at any other time. */
    private static volatile Map<ShapePair, Boolean> supportChecks;
    /** {@code -Dquench.fastStartup.verify=true} checks every reused answer against a fresh check. */
    private static final boolean VERIFY = Boolean.getBoolean("quench.fastStartup.verify");
    private static final AtomicInteger reused = new AtomicInteger();
    private static final AtomicInteger differed = new AtomicInteger();

    private FastStartup() {
    }

    /** Makes the crash report warm-up wait for some work, such as loading the client's native libraries. */
    public static void preloadAfter(CompletableFuture<?> work) {
        beforePreload = work;
    }

    /**
     * Replaces {@code CrashReport.preload()}: reserving the memory a crash needs and building one
     * throwaway report to load its classes, which gathers details about the system, takes a few
     * hundred milliseconds. Nothing waits for it, so it runs on a thread of its own.
     */
    public static void preloadCrashReport() {
        CompletableFuture<?> before = beforePreload;
        Thread.ofPlatform().daemon().name("Quench crash report preload").start(() -> {
            // The client's native libraries set up the folder JNA unpacks itself into, and the
            // report's system details use JNA
            before.handle((result, failure) -> null).join();
            try {
                CrashReport.preload();
            } catch (Throwable t) {
                LOGGER.warn("Couldn't preload crash reports", t);
            }
        });
    }

    /** Called as vanilla starts building every block state's cache, from {@code SolidDebugger.runAndDump}. */
    public static void beginBlockCaches() {
        supportChecks = new ConcurrentHashMap<>();
    }

    /** Called once every block state's cache is built; the remembered checks aren't needed any more. */
    public static void endBlockCaches() {
        Map<ShapePair, Boolean> checks = supportChecks;
        supportChecks = null;
        if (VERIFY && checks != null) {
            LOGGER.info("Support checks while building block state caches: {} made, {} reused, {} reused answers differed from a fresh check",
                    checks.size(), reused.get(), differed.get());
        }
    }

    /**
     * Replaces {@code Shapes.joinIsNotEmpty} in the center and rigid support checks. Its result
     * depends only on the two shapes, which never change once made, and block states share their
     * shapes: thousands of states have the same few. So while the caches are built, each pair of
     * shapes is checked once and the answer reused.
     */
    public static boolean joinIsNotEmpty(VoxelShape first, VoxelShape second, BooleanOp op) {
        Map<ShapePair, Boolean> checks = supportChecks;
        if (checks == null) {
            return Shapes.joinIsNotEmpty(first, second, op);
        }
        ShapePair pair = new ShapePair(first, second, op);
        Boolean known = checks.get(pair);
        if (known == null) {
            known = Shapes.joinIsNotEmpty(first, second, op);
            checks.put(pair, known);
        } else if (VERIFY) {
            reused.incrementAndGet();
            if (known != Shapes.joinIsNotEmpty(first, second, op)) {
                differed.incrementAndGet();
                LOGGER.warn("A reused support check differs from a fresh one, for shapes {} and {}", first, second);
            }
        }
        return known;
    }

    /** Two shapes and an operation, the same only if they're the same instances. */
    private record ShapePair(VoxelShape first, VoxelShape second, BooleanOp op) {
        @Override
        public boolean equals(Object other) {
            return other instanceof ShapePair pair && pair.first == first && pair.second == second && pair.op == op;
        }

        @Override
        public int hashCode() {
            return (System.identityHashCode(first) * 31 + System.identityHashCode(second)) * 31 + System.identityHashCode(op);
        }
    }
}
