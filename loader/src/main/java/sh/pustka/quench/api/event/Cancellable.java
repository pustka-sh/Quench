package sh.pustka.quench.api.event;

/**
 * An event a listener can stop: what it's about doesn't happen. Listeners after one that cancels
 * are skipped, unless they ask for cancelled events with {@link Listen#receiveCancelled()}.
 */
public interface Cancellable extends Event {
    /** Stops what the event is about. */
    void cancel();

    /** Undoes an earlier listener's {@link #cancel()}. */
    void uncancel();

    boolean isCancelled();
}
