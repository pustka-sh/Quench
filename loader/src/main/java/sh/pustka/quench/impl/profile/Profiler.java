package sh.pustka.quench.impl.profile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;

import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.api.Side;
import sh.pustka.quench.impl.Mods;
import sh.pustka.quench.impl.content.Content;
import sh.pustka.quench.impl.event.Events;
import sh.pustka.quench.impl.share.Interners;
import sh.pustka.quench.impl.work.WorkerPool;

/**
 * Quench's tick profiler: how much of each tick, and each frame, every mod takes. While it runs,
 * listeners and block and item behaviors are swapped for copies that time themselves, and Java
 * Flight Recorder samples the server and render threads for the rest, such as Mixins. When it
 * ends, the plain ones are put back, so while it's off nothing is timed.
 */
public final class Profiler {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    private static Session session;

    private Profiler() {
    }

    /**
     * Starts profiling for that many seconds. The report goes to the output a line at a time, on
     * the server thread, and to a file in {@code .quench/profiles}.
     *
     * @return why it can't start, or null once it has
     */
    public static synchronized String start(MinecraftServer server, int seconds, Consumer<String> output) {
        if (session != null) {
            return "The profiler is already running";
        }
        session = new Session(server, seconds, output);
        session.begin();
        return null;
    }

    /** From the server's stopping event: a session still running ends early, with what it has. */
    public static void serverStopping(MinecraftServer server) {
        Session running;
        synchronized (Profiler.class) {
            running = session;
        }
        if (running != null && running.server == server) {
            running.end();
        }
    }

    private static synchronized boolean finish(Session ending) {
        if (session != ending) {
            return false;
        }
        session = null;
        return true;
    }

    private static final class Session implements Events.ListenerTiming, Content.BehaviorTiming {
        private final MinecraftServer server;
        private final int seconds;
        private final Consumer<String> output;
        private final Map<ProfileReport.ListenerKey, LongAdder> listeners = new ConcurrentHashMap<>();
        private final Map<ProfileReport.BehaviorKey, LongAdder> behaviors = new ConcurrentHashMap<>();
        private final Sampler sampler = new Sampler();
        private boolean sampling;
        private Map<String, Long> workersBefore;
        private long startNanos;
        private volatile int frames;
        // The server thread's alone: the ticks counted so far, their time, and the last one counted
        private int ticks;
        private long tickNanos;
        private int lastTick;

        Session(MinecraftServer server, int seconds, Consumer<String> output) {
            this.server = server;
            this.seconds = seconds;
            this.output = output;
        }

        @Override
        public LongAdder counter(String modId, String listener, boolean client) {
            return listeners.computeIfAbsent(new ProfileReport.ListenerKey(modId, listener, client), key -> new LongAdder());
        }

        @Override
        public LongAdder counter(String modId, boolean client) {
            return behaviors.computeIfAbsent(new ProfileReport.BehaviorKey(modId, client), key -> new LongAdder());
        }

        /** On the server thread, as a command runs: the tick it runs in is left out, being half over. */
        void begin() {
            startNanos = System.nanoTime();
            lastTick = server.getTickCount();
            workersBefore = WorkerPool.nanosByMod();
            Events.time(this);
            Content.time(this);
            sampling = sampler.start();
            Thread.ofPlatform().daemon().name("Quench profiler").start(() -> {
                try {
                    for (int second = 0; second < seconds; second++) {
                        Thread.sleep(1000);
                        // The client's frames each second, as its own counter has them
                        frames += ClientFrames.lastSecond();
                        server.execute(this::countTicks);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                server.execute(this::end);
            });
        }

        /**
         * On the server thread, between ticks: adds each tick since the last call, from the server's
         * own record of its last 100 ticks' times. Called each second, so none are missed.
         */
        private void countTicks() {
            long[] times = server.getTickTimesNanos();
            int now = server.getTickCount();
            for (int tick = Math.max(lastTick + 1, now - times.length + 1); tick <= now; tick++) {
                tickNanos += times[tick % times.length];
                ticks++;
            }
            lastTick = Math.max(lastTick, now);
        }

        /** Puts the plain listeners and behaviors back, and reports; only the first call does anything. */
        void end() {
            if (!finish(this)) {
                return;
            }
            countTicks();
            double elapsed = (System.nanoTime() - startNanos) / 1e9;
            Events.time(null);
            Content.time(null);
            sampler.stop();
            Map<ProfileReport.ListenerKey, Long> listenerNanos = new HashMap<>();
            listeners.forEach((key, nanos) -> listenerNanos.put(key, nanos.sum()));
            Map<ProfileReport.BehaviorKey, Long> behaviorNanos = new HashMap<>();
            behaviors.forEach((key, nanos) -> behaviorNanos.put(key, nanos.sum()));
            Map<String, Long> workerNanos = new HashMap<>();
            WorkerPool.nanosByMod().forEach((mod, nanos) -> {
                long spent = nanos - workersBefore.getOrDefault(mod, 0L);
                if (spent > 0) {
                    workerNanos.put(mod, spent);
                }
            });
            Map<String, Map<String, Long>> samples = new HashMap<>();
            if (sampling) {
                for (String thread : Sampler.THREADS) {
                    samples.put(thread, sampler.on(thread));
                }
            }
            Map<String, String> names = new HashMap<>();
            Mods.all().forEach(mod -> names.put(mod.id(), mod.name()));
            List<String> lines = ProfileReport.lines(new ProfileReport.Data(elapsed, ticks, ticks == 0 ? 0 : tickNanos / 1e6 / ticks, frames,
                    listenerNanos, behaviorNanos, workerNanos, samples, names, Interners.reports()));
            Path file = save(lines);
            lines.forEach(output);
            if (file != null) {
                output.accept("Saved to " + file);
            }
        }

        private static Path save(List<String> lines) {
            Path folder = Mods.gameDirectory().resolve(".quench").resolve("profiles");
            Path file = folder.resolve("profile-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss")) + ".txt");
            try {
                Files.createDirectories(folder);
                Files.write(file, lines);
                return file;
            } catch (IOException e) {
                LOGGER.warn("Couldn't save the profile to {}", file, e);
                return null;
            }
        }
    }

    /** The client's frames in its last second, or 0 on a dedicated server, whose classes have no client. */
    private static final class ClientFrames {
        static int lastSecond() {
            return Mods.side() == Side.CLIENT ? net.minecraft.client.Minecraft.getInstance().getFps() : 0;
        }
    }
}
