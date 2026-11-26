package sh.pustka.quench.impl.event;

import sh.pustka.quench.api.event.Cancellable;
import sh.pustka.quench.api.event.Event;

/**
 * The object behind every event Quench fires. Each thread keeps a few per event type and reuses
 * them, so firing allocates nothing; {@link #clear()} drops what one referred to once it's done.
 */
public abstract class EventImpl implements Event {
    /** Only {@link Cancellable} events set it; for others it stays false. */
    boolean cancelled;
    /** The pool this object belongs to, so finishing with it needs no thread-local lookup. */
    Dispatcher.Pool<?> pool;

    /** Drops its references, so a reused event doesn't keep a world or player alive. */
    protected abstract void clear();

    /** The base of every cancellable event. */
    public abstract static class CancellableImpl extends EventImpl implements Cancellable {
        @Override
        public void cancel() {
            cancelled = true;
        }

        @Override
        public void uncancel() {
            cancelled = false;
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }
    }
}
