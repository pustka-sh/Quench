package sh.pustka.quench.impl.work;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import sh.pustka.quench.api.work.Job;
import sh.pustka.quench.api.work.Workers;

/** Jobs, with a queue the test drains standing in for the server thread. */
class WorkerPoolTest {
    /** Tasks handed back to the "main thread", run when the test drains them, as a server runs its queue between ticks. */
    private final LinkedBlockingQueue<Runnable> mainQueue = new LinkedBlockingQueue<>();

    private void drainMain(int tasks) throws InterruptedException {
        for (int i = 0; i < tasks; i++) {
            Runnable task = mainQueue.poll(10, TimeUnit.SECONDS);
            if (task == null) {
                throw new AssertionError("nothing was handed back to the main thread");
            }
            task.run();
        }
    }

    @Test
    void jobsRunOnWorkersAndHandTheirResultBackToTheMainThread() throws InterruptedException {
        List<String> seen = new CopyOnWriteArrayList<>();
        Job<Integer> job = WorkerPool.submit(() -> {
            seen.add("worker: " + Workers.isWorkerThread() + " " + Thread.currentThread().getName().startsWith("Quench Worker-"));
            return 6 * 7;
        }, mainQueue::add);
        job.thenOnMain(answer -> seen.add("main: " + answer + " " + Workers.isWorkerThread()));

        drainMain(1);

        assertEquals(List.of("worker: true true", "main: 42 false"), seen);
        assertTrue(job.isDone());
    }

    @Test
    void failuresGoToOnFailureOnTheMainThread() throws InterruptedException {
        List<String> seen = new CopyOnWriteArrayList<>();
        Job<Object> job = WorkerPool.submit(() -> {
            throw new IllegalStateException("no path");
        }, mainQueue::add);
        job.thenOnMain(result -> seen.add("never"));
        job.onFailure(failure -> seen.add("failed: " + failure.getMessage()));

        drainMain(1);

        assertEquals(List.of("failed: no path"), seen);
    }

    @Test
    void aCancelledJobsCallbacksNeverRun() throws InterruptedException {
        CountDownLatch release = new CountDownLatch(1);
        List<String> seen = new CopyOnWriteArrayList<>();
        Job<String> job = WorkerPool.submit(() -> {
            release.await();
            return "late";
        }, mainQueue::add);
        job.thenOnMain(seen::add);

        job.cancel();
        release.countDown();

        assertTrue(job.isDone());
        Runnable handedBack = mainQueue.poll(2, TimeUnit.SECONDS);
        if (handedBack != null) {
            handedBack.run();
        }
        assertEquals(List.of(), seen, "a job cancelled while running finishes, but nothing is handed back");
    }

    /** Without a server or client thread to go back to, there's nowhere to hand a result. */
    @Test
    void onlyJobsFromAMainThreadCanHandBack() {
        Job<String> job = WorkerPool.submit(() -> "done", null);

        assertThrows(IllegalStateException.class, () -> job.thenOnMain(result -> { }));
    }

    @Test
    void eachJobsTimeCountsTowardItsMod() throws InterruptedException {
        long before = WorkerPool.nanosByMod().getOrDefault("unknown", 0L);
        WorkerPool.submit(() -> {
            Thread.sleep(20);
            return null;
        }, mainQueue::add).thenOnMain(result -> { });

        drainMain(1);

        // A test class isn't any mod's, so its jobs count as unknown
        assertTrue(WorkerPool.nanosByMod().get("unknown") - before >= TimeUnit.MILLISECONDS.toNanos(20));
        assertFalse(WorkerPool.isWorkerThread());
    }
}
