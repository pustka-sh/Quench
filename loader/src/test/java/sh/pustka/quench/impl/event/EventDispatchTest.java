package sh.pustka.quench.impl.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import sh.pustka.quench.api.event.Priority;
import sh.pustka.quench.api.event.server.ServerTickEvent;

/** Dispatching and binding, without Minecraft: the server tick hooks take a null server here. */
class EventDispatchTest {
    private static final String TICK = ServerTickEvent.Start.class.getName();
    static final List<String> CALLS = new ArrayList<>();
    static long count;

    @AfterEach
    void unbind() {
        Events.bind(List.of(), false, getClass().getClassLoader());
        CALLS.clear();
    }

    private static Events.Entry entry(String mod, String method, Priority priority) {
        return new Events.Entry(mod, mod.substring(0, 1).toUpperCase() + mod.substring(1), Listeners.class.getName() + "." + method,
                TICK, priority, false);
    }

    @Test
    void listenersRunByPriorityThenInModOrder() {
        Events.bind(List.of(entry("alpha", "first", Priority.NORMAL), entry("beta", "second", Priority.EARLY),
                entry("alpha", "third", Priority.LATEST), entry("beta", "fourth", Priority.NORMAL)), false, getClass().getClassLoader());

        ServerHooks.tickStart(null);

        assertEquals(List.of("second", "first", "fourth", "third"), CALLS);
    }

    @Test
    void anEventNobodyListensToHasNoDispatcher() {
        Events.bind(List.of(entry("alpha", "first", Priority.NORMAL)), false, getClass().getClassLoader());
        Events.bind(List.of(), false, getClass().getClassLoader());

        assertNull(ServerHooks.tickStart, "the hook sees null and returns at once");
    }

    @Test
    void listenersCanBePrivate() {
        Events.bind(List.of(entry("alpha", "hidden", Priority.NORMAL)), false, getClass().getClassLoader());

        ServerHooks.tickStart(null);

        assertEquals(List.of("hidden"), CALLS);
    }

    @Test
    void aCancelledEventSkipsLaterListenersUnlessTheyAsk() {
        List<String> seen = new ArrayList<>();
        Dispatcher<Ping> dispatcher = new Dispatcher<>("Ping", Ping::new, List.of(
                bound(event -> {
                    seen.add("cancels");
                    event.cancel();
                }, false),
                bound(event -> seen.add("skipped"), false),
                bound(event -> seen.add("asked: " + event.isCancelled()), true)));

        assertTrue(dispatcher.fire(dispatcher.acquire()), "fire says it was cancelled");
        assertEquals(List.of("cancels", "asked: true"), seen);
        assertTrue(!dispatcher.acquire().isCancelled(), "a reused event starts out not cancelled");
    }

    @Test
    void eventsNestWithoutSharingAnObject() {
        List<Ping> seen = new ArrayList<>();
        Dispatcher<Ping>[] self = new Dispatcher[1];
        self[0] = new Dispatcher<>("Ping", Ping::new, List.of(bound(event -> {
            seen.add(event);
            if (event.value < 3) {
                Ping inner = self[0].acquire();
                inner.value = event.value + 1;
                self[0].fire(inner);
            }
            assertTrue(event.value > 0, "an outer event keeps its own values while inner ones run");
        }, false)));
        Ping outer = self[0].acquire();
        outer.value = 1;
        self[0].fire(outer);

        assertEquals(3, seen.size());
        assertNotSame(seen.get(0), seen.get(1));
        assertEquals(0, outer.value, "fired events are cleared for reuse");
    }

    @Test
    void aListenerThatThrowsIsNamedWithItsMod() {
        Events.bind(List.of(entry("alpha", "first", Priority.NORMAL), entry("beta", "fails", Priority.NORMAL)), false,
                getClass().getClassLoader());

        ListenerException e = assertThrows(ListenerException.class, () -> ServerHooks.tickStart(null));

        assertEquals("beta", e.modId());
        assertEquals("Beta (beta) crashed in its listener " + Listeners.class.getName() + ".fails for Start", e.getMessage());
        assertEquals(List.of("first"), CALLS, "the listener before it still ran");
    }

    @Test
    void aListenerQuenchCantFindIsReportedWithItsMod() {
        Events.BindingException e = assertThrows(Events.BindingException.class, () -> Events.bind(
                List.of(entry("alpha", "missing", Priority.NORMAL)), false, getClass().getClassLoader()));

        assertEquals("alpha", e.modId());
        assertTrue(e.getMessage().startsWith("Alpha (alpha) has a listener Quench couldn't bind: " + Listeners.class.getName() + ".missing"),
                e.getMessage());
    }

    @Test
    void eventsQuenchDoesntFireAreReported() {
        Events.Entry unknown = new Events.Entry("alpha", "Alpha", Listeners.class.getName() + ".first", "com.example.MadeUpEvent",
                Priority.NORMAL, false);

        Events.BindingException e = assertThrows(Events.BindingException.class, () -> Events.bind(List.of(unknown), false,
                getClass().getClassLoader()));

        assertTrue(e.getMessage().contains("listens to com.example.MadeUpEvent"), e.getMessage());
    }

    /** While the tick profiler runs, listeners time themselves; afterwards the plain ones are back. */
    @Test
    void theProfilerTimesListenersOnlyWhileItRuns() {
        Events.bind(List.of(entry("alpha", "count", Priority.NORMAL)), false, getClass().getClassLoader());
        java.util.concurrent.atomic.LongAdder nanos = new java.util.concurrent.atomic.LongAdder();
        List<String> asked = new ArrayList<>();

        Events.time((mod, listener, client) -> {
            asked.add(mod + " " + listener + " " + client);
            return nanos;
        });
        ServerHooks.tickStart(null);
        long timed = nanos.sum();
        Events.time(null);
        ServerHooks.tickStart(null);

        assertEquals(List.of("alpha " + Listeners.class.getName() + ".count false"), asked);
        assertTrue(timed > 0, "the timed listener added its time");
        assertEquals(timed, nanos.sum(), "once the profiler stops, nothing is timed");
        assertEquals(2, count);
    }

    /** A dedicated server never loads a client listener's class, which may use client-only code. */
    @Test
    void clientListenersAreLeftOutOnADedicatedServer() {
        Events.Entry client = new Events.Entry("alpha", "Alpha", "com.example.NoSuchClass.onTick",
                "sh.pustka.quench.api.event.client.ClientTickEvent$End", Priority.NORMAL, false);

        assertEquals(0, Events.bind(List.of(client), false, getClass().getClassLoader()));
    }

    /**
     * The spec's event dispatch metric: 1M dispatches to 10 listeners, with no allocation per
     * dispatch. Bound and fired the way the game does: index entries through LambdaMetafactory, and
     * the server tick hook.
     */
    @Test
    void aMillionDispatchesToTenListenersAllocateNothing() {
        List<Events.Entry> entries = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            entries.add(entry("mod" + i, "count", Priority.values()[i % Priority.values().length]));
        }
        Events.bind(entries, false, getClass().getClassLoader());
        com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        for (int i = 0; i < 300_000; i++) {
            ServerHooks.tickStart(null);
        }

        count = 0;
        long bytesBefore = threads.getCurrentThreadAllocatedBytes();
        long start = System.nanoTime();
        for (int i = 0; i < 1_000_000; i++) {
            ServerHooks.tickStart(null);
        }
        long nanos = System.nanoTime() - start;
        long allocated = threads.getCurrentThreadAllocatedBytes() - bytesBefore;

        assertEquals(10_000_000, count);
        System.out.printf("1M dispatches to 10 listeners: %.1f ns per dispatch, %d bytes allocated%n", nanos / 1e6, allocated);
        assertTrue(allocated < 1024, "allocated " + allocated + " bytes over 1M dispatches");
    }

    private static Dispatcher.Bound<Ping> bound(Listener<Ping> listener, boolean receiveCancelled) {
        return new Dispatcher.Bound<>(listener, receiveCancelled, "test", "Test", "test listener");
    }

    static final class Ping extends EventImpl.CancellableImpl {
        int value;

        @Override
        protected void clear() {
            value = 0;
        }
    }

    /** Listeners as a mod writes them: static, one parameter, the event. */
    static final class Listeners {
        static void first(ServerTickEvent.Start event) {
            CALLS.add("first");
        }

        static void second(ServerTickEvent.Start event) {
            CALLS.add("second");
        }

        static void third(ServerTickEvent.Start event) {
            CALLS.add("third");
        }

        static void fourth(ServerTickEvent.Start event) {
            CALLS.add("fourth");
        }

        private static void hidden(ServerTickEvent.Start event) {
            CALLS.add("hidden");
        }

        static void fails(ServerTickEvent.Start event) {
            throw new IllegalStateException("a listener's bug");
        }

        static void count(ServerTickEvent.Start event) {
            count++;
        }
    }
}
