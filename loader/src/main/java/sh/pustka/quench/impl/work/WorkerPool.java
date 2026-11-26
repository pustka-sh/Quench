package sh.pustka.quench.impl.work;

import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

import net.minecraft.server.MinecraftServer;

import sh.pustka.quench.api.Side;
import sh.pustka.quench.api.work.Job;
import sh.pustka.quench.impl.ModOwners;
import sh.pustka.quench.impl.Mods;
import sh.pustka.quench.impl.event.ServerHooks;

/**
 * Quench's worker threads. The pool starts with the first job, so a game where no mod submits any
 * has no worker threads at all. Each job remembers the thread that submitted it, the server's or the
 * client's, to hand its result back there, and the mod that submitted it, whose time it counts.
 */
public final class WorkerPool {
    private static final int THREADS = Integer.getInteger("quench.workers", Math.max(1, Runtime.getRuntime().availableProcessors() / 2));
    private static final Map<String, LongAdder> NANOS = new ConcurrentHashMap<>();
    private static volatile ExecutorService pool;

    private WorkerPool() {
    }

    /** The pool's threads, below normal priority, so the game's own threads come first. */
    private static final class WorkerThread extends Thread {
        WorkerThread(Runnable task, int number) {
            super(task, "Quench Worker-" + number);
            setDaemon(true);
            setPriority(Thread.NORM_PRIORITY - 1);
        }
    }

    private static ExecutorService pool() {
        ExecutorService current = pool;
        if (current == null) {
            synchronized (WorkerPool.class) {
                current = pool;
                if (current == null) {
                    AtomicInteger number = new AtomicInteger();
                    current = Executors.newFixedThreadPool(THREADS, task -> new WorkerThread(task, number.incrementAndGet()));
                    pool = current;
                }
            }
        }
        return current;
    }

    public static <T> Job<T> submit(Callable<T> task) {
        return submit(task, mainExecutor());
    }

    /** With the thread to hand results back to given, for tests, which have no server or client thread. */
    static <T> Job<T> submit(Callable<T> task, Executor main) {
        JobImpl<T> job = new JobImpl<>(ModOwners.caller(), main);
        job.start(pool(), task);
        return job;
    }

    public static int threads() {
        return THREADS;
    }

    public static boolean isWorkerThread() {
        return Thread.currentThread() instanceof WorkerThread;
    }

    /** Each mod's jobs' time so far, in nanoseconds, by mod id; jobs from code no mod owns count as "unknown". */
    public static Map<String, Long> nanosByMod() {
        Map<String, Long> result = new java.util.TreeMap<>();
        NANOS.forEach((mod, nanos) -> result.put(mod, nanos.sum()));
        return result;
    }

    static void count(String mod, long nanos) {
        NANOS.computeIfAbsent(mod == null ? "unknown" : mod, m -> new LongAdder()).add(nanos);
    }

    /** The thread a job's results go back to: the running server's, or the client's, if that's the one submitting; otherwise null. */
    private static Executor mainExecutor() {
        MinecraftServer server = ServerHooks.running();
        if (server != null && server.isSameThread()) {
            return server;
        }
        if (Mods.side() == Side.CLIENT) {
            return ClientThread.executorIfOn();
        }
        return null;
    }

    /** Only asked on the client, whose classes a dedicated server doesn't have. */
    private static final class ClientThread {
        static Executor executorIfOn() {
            net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
            return client != null && client.isSameThread() ? client : null;
        }
    }
}
