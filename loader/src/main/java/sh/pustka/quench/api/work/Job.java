package sh.pustka.quench.api.work;

import java.util.function.Consumer;

/**
 * Work running on Quench's worker threads, from {@link Workers}. Hand its result back with
 * {@link #thenOnMain}, which runs on the thread that submitted it, where worlds and players may be
 * used again.
 *
 * @param <T> what it gives back
 */
public interface Job<T> {
    /**
     * Once the job is done, runs this with its result on the thread that submitted it: the server
     * thread, or the client's, at its next chance. Not called if the job failed or was cancelled. A
     * job submitted from any other thread can't hand back this way.
     *
     * @throws IllegalStateException if the job wasn't submitted from the server or the client's thread
     */
    Job<T> thenOnMain(Consumer<? super T> callback);

    /**
     * If the job throws, runs this with what it threw, on the thread that submitted it. Without one,
     * the failure is logged, naming the mod; the game carries on either way.
     */
    Job<T> onFailure(Consumer<? super Throwable> callback);

    /** Whether it finished, failed or was cancelled. */
    boolean isDone();

    /**
     * Stops the job: one that hasn't started never does, and a running one finishes, but its
     * callbacks don't run.
     */
    void cancel();
}
