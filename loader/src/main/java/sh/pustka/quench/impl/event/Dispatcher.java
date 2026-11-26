package sh.pustka.quench.impl.event;

import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

/**
 * Runs one event type's listeners, in priority order. Hooks in vanilla code only call one when the
 * event has listeners at all, so an event nobody listens to costs a field read and a branch.
 *
 * <p>A hook fires an event in three steps, none of which allocates once the thread has fired it
 * before: {@link #acquire()} an event object, fill it in, then {@link #fire} it, which also clears
 * and returns it. Events nest: a listener that breaks a block fires another block event while its
 * own is still running, so each thread keeps a small stack of objects per event type.
 *
 * @param <E> the event's implementation class
 */
public final class Dispatcher<E extends EventImpl> {
    /** One listener as bound: what to call, whether it sees cancelled events, and whose it is. */
    public record Bound<E>(Listener<? super E> listener, boolean receiveCancelled, String modId, String modName, String name) {
    }

    /** One thread's event objects for this type: in use up to {@code depth}, free above it. */
    static final class Pool<E> {
        Object[] events = new Object[2];
        int depth;
    }

    private final String eventName;
    private final Supplier<? extends E> factory;
    private final Listener<? super E>[] listeners;
    private final boolean[] receiveCancelled;
    private final Bound<E>[] bound;
    private final ThreadLocal<Pool<E>> pools = ThreadLocal.withInitial(Pool::new);

    @SuppressWarnings("unchecked")
    public Dispatcher(String eventName, Supplier<? extends E> factory, List<Bound<E>> listeners) {
        this.eventName = eventName;
        this.factory = factory;
        this.bound = listeners.toArray(Bound[]::new);
        this.listeners = new Listener[bound.length];
        this.receiveCancelled = new boolean[bound.length];
        for (int i = 0; i < bound.length; i++) {
            this.listeners[i] = bound[i].listener();
            this.receiveCancelled[i] = bound[i].receiveCancelled();
        }
    }

    /** This thread's next free event object, not cancelled. Fill it in, then {@link #fire} it. */
    @SuppressWarnings("unchecked")
    public E acquire() {
        Pool<E> pool = pools.get();
        int depth = pool.depth;
        if (depth == pool.events.length) {
            pool.events = Arrays.copyOf(pool.events, depth * 2);
        }
        E event = (E) pool.events[depth];
        if (event == null) {
            event = factory.get();
            event.pool = pool;
            pool.events[depth] = event;
        }
        pool.depth = depth + 1;
        event.cancelled = false;
        return event;
    }

    /**
     * Runs every listener, then clears the event and hands it back for reuse.
     *
     * @return whether a listener cancelled it
     * @throws ListenerException naming the mod, if a listener throws
     */
    public boolean fire(E event) {
        Listener<? super E>[] all = listeners;
        try {
            for (int i = 0; i < all.length; i++) {
                if (event.cancelled && !receiveCancelled[i]) {
                    continue;
                }
                try {
                    all[i].accept(event);
                } catch (ListenerException e) {
                    // A nested event's listener: it already names its mod
                    throw e;
                } catch (RuntimeException | LinkageError e) {
                    Bound<E> failed = bound[i];
                    throw new ListenerException(failed.modId(), failed.modName() + " (" + failed.modId() + ") crashed in its listener "
                            + failed.name() + " for " + eventName, e);
                }
            }
            return event.cancelled;
        } finally {
            event.clear();
            event.pool.depth--;
        }
    }

    /** The listeners, in the order they run. */
    public List<Bound<E>> listeners() {
        return List.of(bound);
    }
}
