package sh.pustka.quench.impl.profile;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordedStackTrace;
import jdk.jfr.consumer.RecordedThread;
import jdk.jfr.consumer.RecordingStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.impl.crash.QuenchCrashes;

/**
 * Samples the server and render threads with Java Flight Recorder while the profiler runs, and
 * puts each sample down to the mod nearest the top of its stack: its own class, or a Mixin handler
 * it injected. That covers what exact timing can't, such as Mixins. A sample with no mod on its
 * stack counts as Quench's if Quench's own code is there, and as Minecraft's otherwise.
 */
final class Sampler {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    static final String MINECRAFT = "minecraft";
    private static final String QUENCH = "quench";
    static final List<String> THREADS = List.of("Server thread", "Render thread");
    /** How often each thread is sampled while it runs Java code: Flight Recorder's own "profile" setting. */
    static final Duration PERIOD = Duration.ofMillis(10);

    /** Samples per thread, then per owner. */
    private final Map<String, Map<String, LongAdder>> samples = new ConcurrentHashMap<>();
    private RecordingStream stream;

    /** Starts sampling; false if this Java has no Flight Recorder. */
    boolean start() {
        try {
            stream = new RecordingStream();
            stream.enable("jdk.ExecutionSample").withPeriod(PERIOD);
            stream.onEvent("jdk.ExecutionSample", this::sample);
            stream.startAsync();
            return true;
        } catch (RuntimeException | LinkageError e) {
            LOGGER.warn("The tick profiler couldn't start Java Flight Recorder, so it only times what Quench calls", e);
            stream = null;
            return false;
        }
    }

    /**
     * Stops sampling, once the samples still on their way are in: Flight Recorder hands them over
     * about once a second, so closing the stream at once would lose the last second.
     */
    void stop() {
        if (stream != null) {
            try {
                stream.stop();
            } finally {
                stream.close();
            }
        }
    }

    private void sample(RecordedEvent event) {
        RecordedThread thread = event.getThread("sampledThread");
        String name = thread == null ? null : thread.getJavaName();
        if (name == null || !THREADS.contains(name)) {
            return;
        }
        String owner = MINECRAFT;
        RecordedStackTrace stack = event.getStackTrace();
        if (stack != null) {
            for (RecordedFrame frame : stack.getFrames()) {
                if (!frame.isJavaFrame() || frame.getMethod() == null) {
                    continue;
                }
                String found = QuenchCrashes.ownerOfFrame(frame.getMethod().getType().getName(), frame.getMethod().getName());
                if (found == null) {
                    continue;
                }
                if (!found.equals(QUENCH)) {
                    owner = found;
                    break;
                }
                // Quench's code often runs for a mod further down, such as a HUD canvas drawing for its
                // listener: that's the mod's cost, so Quench gets it only if no mod is on the stack
                owner = QUENCH;
            }
        }
        samples.computeIfAbsent(name, n -> new ConcurrentHashMap<>()).computeIfAbsent(owner, o -> new LongAdder()).increment();
    }

    /** Each owner's samples on a thread, most first by name order; empty if it never ran. */
    Map<String, Long> on(String thread) {
        Map<String, Long> counts = new TreeMap<>();
        samples.getOrDefault(thread, Map.of()).forEach((owner, count) -> counts.put(owner, count.sum()));
        return counts;
    }
}
