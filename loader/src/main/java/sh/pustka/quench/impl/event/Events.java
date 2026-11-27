package sh.pustka.quench.impl.event;

import java.lang.invoke.CallSite;
import java.lang.invoke.LambdaMetafactory;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.api.event.Priority;

/**
 * Binds every mod's listeners from the index Tongs wrote into its {@code quench.mod.json}: each
 * {@code @Listen} method becomes a {@link Listener} made by LambdaMetafactory, so calling it is a
 * direct call to the method. Nothing looks through a mod's classes: the index says where each
 * listener is, and only the listener's own class is loaded, without running its static initializer.
 */
public final class Events {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    private static final MethodType LISTENER = MethodType.methodType(Listener.class);
    private static final MethodType ACCEPT = MethodType.methodType(void.class, Object.class);

    /**
     * One entry of a mod's listener index.
     *
     * @param method the listener's class and method, such as {@code com.example.Listeners.onTick}
     * @param event  its event's binary name, such as {@code sh.pustka.quench.api.event.server.ServerTickEvent$End}
     */
    public record Entry(String modId, String modName, String method, String event, Priority priority, boolean receiveCancelled) {
    }

    /** A listener that couldn't be bound; the message names the mod. */
    public static final class BindingException extends RuntimeException {
        private final String modId;

        BindingException(String modId, String message, Throwable cause) {
            super(message, cause);
            this.modId = modId;
        }

        public String modId() {
            return modId;
        }
    }

    private Events() {
    }

    /**
     * Binds the listeners, in mod load order, and gives each event type its dispatcher, or none if
     * nobody listens. Listeners to client events are left out on a dedicated server. Calling it again
     * rebinds everything from scratch, as hot reload does.
     *
     * @return how many listeners were bound
     */
    public static synchronized int bind(List<Entry> entries, boolean client, ClassLoader loader) {
        Map<EventTypes.EventType<?>, List<Ranked>> byType = new HashMap<>();
        int order = 0;
        for (Entry entry : entries) {
            EventTypes.EventType<?> type = EventTypes.byName(entry.event());
            if (type == null) {
                throw new BindingException(entry.modId(), entry.modName() + " (" + entry.modId() + ") listens to " + entry.event()
                        + " in " + entry.method() + ", but this Quench doesn't fire that event; it may need a newer Quench", null);
            }
            if (type.client() && !client) {
                continue;
            }
            if (entry.receiveCancelled() && !type.cancellable()) {
                LOGGER.warn("{}'s listener {} asks for cancelled events, but {} can't be cancelled", entry.modName(), entry.method(),
                        type.api().getSimpleName());
            }
            Listener<?> listener = bindOne(entry, type, loader);
            byType.computeIfAbsent(type, t -> new ArrayList<>()).add(new Ranked(entry, listener, order++));
        }
        int bound = 0;
        BOUND.clear();
        for (EventTypes.EventType<?> type : EventTypes.all()) {
            List<Ranked> listeners = byType.getOrDefault(type, List.of());
            // A type nobody listens to, and never did, is left alone, so its hooks' class isn't even loaded
            if (!listeners.isEmpty() || INSTALLED.remove(type)) {
                install(type, listeners);
                if (!listeners.isEmpty()) {
                    INSTALLED.add(type);
                    BOUND.put(type, listeners);
                }
            }
            bound += listeners.size();
        }
        return bound;
    }

    /** The event types that have a dispatcher now, so rebinding can take away the ones nobody listens to anymore. */
    private static final java.util.Set<EventTypes.EventType<?>> INSTALLED = new java.util.HashSet<>();
    /** Each event type's listeners as bound, so the tick profiler can time them and put them back. */
    private static final Map<EventTypes.EventType<?>, List<Ranked>> BOUND = new HashMap<>();
    /** Where listeners add up their time while the tick profiler runs; null the rest of the time. */
    private static ListenerTiming timing;

    /** Where timed listeners add up their time, while the tick profiler runs. */
    public interface ListenerTiming {
        /** The counter for one listener's nanoseconds; {@code client} for a client event's. */
        java.util.concurrent.atomic.LongAdder counter(String modId, String listener, boolean client);
    }

    /**
     * Times every listener into the given counters, or with null puts the plain ones back. The
     * dispatchers are made again either way, so while the profiler is off, firing an event costs
     * exactly what it did before.
     */
    public static synchronized void time(ListenerTiming timing) {
        Events.timing = timing;
        BOUND.forEach(Events::install);
    }

    /** A listener that adds up how long it takes. */
    private record Timed<E>(Listener<E> listener, java.util.concurrent.atomic.LongAdder nanos) implements Listener<E> {
        @Override
        public void accept(E event) {
            long start = System.nanoTime();
            try {
                listener.accept(event);
            } finally {
                nanos.add(System.nanoTime() - start);
            }
        }
    }

    private record Ranked(Entry entry, Listener<?> listener, int order) {
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static <E extends EventImpl> void install(EventTypes.EventType<E> type, List<Ranked> listeners) {
        if (listeners.isEmpty()) {
            type.install().accept(null);
            return;
        }
        List<Ranked> sorted = new ArrayList<>(listeners);
        // Priority first; within one priority, mod load order and then the index's own order
        sorted.sort(Comparator.comparing((Ranked ranked) -> ranked.entry().priority()).thenComparingInt(Ranked::order));
        List<Dispatcher.Bound<E>> bound = new ArrayList<>();
        for (Ranked ranked : sorted) {
            Entry entry = ranked.entry();
            Listener listener = ranked.listener();
            if (timing != null) {
                listener = new Timed<>(listener, timing.counter(entry.modId(), entry.method(), type.client()));
            }
            bound.add(new Dispatcher.Bound<>(listener, entry.receiveCancelled(), entry.modId(), entry.modName(), entry.method()));
        }
        type.install().accept(new Dispatcher<>(type.api().getSimpleName(), type.factory(), bound));
    }

    /**
     * The listener's method through a lookup with private access to its class, so it can be private
     * too. LambdaMetafactory then makes a class that calls it directly, as a lambda in the mod's own
     * code would.
     */
    private static Listener<?> bindOne(Entry entry, EventTypes.EventType<?> type, ClassLoader loader) {
        int dot = entry.method().lastIndexOf('.');
        if (dot <= 0) {
            throw new BindingException(entry.modId(), entry.modName() + "'s listener index names \"" + entry.method()
                    + "\", which isn't a class and method; rebuild the mod with Tongs", null);
        }
        String className = entry.method().substring(0, dot);
        String methodName = entry.method().substring(dot + 1);
        try {
            Class<?> owner = Class.forName(className, false, loader);
            MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(owner, MethodHandles.lookup());
            MethodType methodType = MethodType.methodType(void.class, type.api());
            MethodHandle handle = lookup.findStatic(owner, methodName, methodType);
            CallSite site = LambdaMetafactory.metafactory(lookup, "accept", LISTENER, ACCEPT, handle, methodType);
            return (Listener<?>) site.getTarget().invoke();
        } catch (Throwable e) {
            if (e instanceof Error error && !(error instanceof LinkageError)) {
                throw error;
            }
            throw new BindingException(entry.modId(), entry.modName() + " (" + entry.modId() + ") has a listener Quench couldn't bind: "
                    + entry.method() + " for " + type.api().getSimpleName() + " (" + e + "); rebuild the mod with Tongs", e);
        }
    }
}
