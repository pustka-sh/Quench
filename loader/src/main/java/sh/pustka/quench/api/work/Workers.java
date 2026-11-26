package sh.pustka.quench.api.work;

import java.util.concurrent.Callable;

import sh.pustka.quench.impl.work.WorkerPool;

/**
 * Quench's worker threads, for heavy work that would otherwise hold up the server's ticks or the
 * client's frames: searches, pathfinding, generating or processing data. Worlds and players aren't
 * safe to use from a worker; read a world through a {@code QWorld.snapshot} taken first, and change
 * it from {@link Job#thenOnMain}.
 *
 * <pre>{@code
 * WorldSnapshot area = world.snapshot(from, to);              // on the server thread
 * Workers.submit(() -> findLogs(area, start))                 // on a worker
 *        .thenOnMain(logs -> logs.forEach(player::breakBlock)); // back on the server thread
 * }</pre>
 *
 * <p>The pool has half as many threads as the machine has cores, at least one, at a priority below
 * the game's own threads; {@code -Dquench.workers=N} sets it. Each job's time counts toward its
 * mod in Quench's tick profiler.
 */
public final class Workers {
    private Workers() {
    }

    /** Runs the task on a worker thread. */
    public static <T> Job<T> submit(Callable<T> task) {
        return WorkerPool.submit(task);
    }

    /** Runs the task on a worker thread; its job gives back null. */
    public static Job<Void> run(Runnable task) {
        return WorkerPool.submit(() -> {
            task.run();
            return null;
        });
    }

    /** How many worker threads there are. */
    public static int threads() {
        return WorkerPool.threads();
    }

    /** True on one of Quench's worker threads. */
    public static boolean isWorkerThread() {
        return WorkerPool.isWorkerThread();
    }
}
