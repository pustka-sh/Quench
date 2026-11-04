package sh.pustka.quench.bench.probe;

import java.io.IOException;
import java.lang.instrument.Instrumentation;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Java agent the harness attaches to every benchmarked game, whichever loader runs it. When
 * the game reaches its marker (title screen or server ready) it records how long the process
 * took and what it used, writes one JSON object to the file named in the agent arguments,
 * and ends the process.
 *
 * <p>Game code calls the static methods here through {@link ProbeTransformer}, by reflection
 * through the system class loader, which loaded this agent.
 */
public final class Probe {
    private static final AtomicBoolean MARKED = new AtomicBoolean();
    private static Path output;

    private Probe() {
    }

    public static void premain(String arguments, Instrumentation instrumentation) {
        if (arguments == null || arguments.isBlank()) {
            throw new IllegalArgumentException("The probe needs an output file: -javaagent:probe.jar=<file>");
        }
        output = Path.of(arguments);
        instrumentation.addTransformer(new ProbeTransformer());
    }

    /** Called from LoadingOverlay right after it removes itself, once the screen below is fully visible. */
    public static void loadingOverlayClosed(Object overlay) {
        mark("title_screen", currentScreen(overlay));
    }

    /** Called from DedicatedServer.initServer with its (boxed) result, just after "Done" is logged. */
    public static void serverStarted(Object started) {
        if (Boolean.TRUE.equals(started)) {
            mark("server_ready", null);
        }
    }

    private static void mark(String event, String screen) {
        if (!MARKED.compareAndSet(false, true)) {
            return;
        }
        // Times and CPU are read before the GC below, which would otherwise add to them
        long now = System.currentTimeMillis();
        long processStart = ProcessHandle.current().info().startInstant().map(Instant::toEpochMilli).orElse(-1L);
        long uptime = ManagementFactory.getRuntimeMXBean().getUptime();
        long cpuNanos = ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os
                ? os.getProcessCpuTime() : -1;
        long classes = ManagementFactory.getClassLoadingMXBean().getTotalLoadedClassCount();

        System.gc();
        MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        MemoryUsage nonHeap = ManagementFactory.getMemoryMXBean().getNonHeapMemoryUsage();

        String json = "{"
                + "\"event\":\"" + event + "\","
                + "\"screen\":" + (screen == null ? "null" : "\"" + screen + "\"") + ","
                + "\"startToMarkMs\":" + (processStart < 0 ? -1 : now - processStart) + ","
                + "\"jvmUptimeMs\":" + uptime + ","
                + "\"cpuTimeMs\":" + (cpuNanos < 0 ? -1 : cpuNanos / 1_000_000) + ","
                + "\"loadedClasses\":" + classes + ","
                + "\"heapUsedBytes\":" + heap.getUsed() + ","
                + "\"heapCommittedBytes\":" + heap.getCommitted() + ","
                + "\"nonHeapUsedBytes\":" + nonHeap.getUsed() + ","
                + "\"javaVersion\":\"" + System.getProperty("java.version") + "\""
                + "}";
        try {
            Files.writeString(output, json);
        } catch (IOException e) {
            e.printStackTrace();
        }
        // halt, not exit: shutdown hooks would save worlds and options, which isn't startup work
        Runtime.getRuntime().halt(0);
    }

    /** The class of the screen showing, so the harness can reject runs that stopped on another screen. */
    private static String currentScreen(Object overlay) {
        try {
            Class<?> minecraft = Class.forName("net.minecraft.client.Minecraft", false, overlay.getClass().getClassLoader());
            Object instance = minecraft.getMethod("getInstance").invoke(null);
            Object gui = minecraft.getField("gui").get(instance);
            Object screen = gui.getClass().getMethod("screen").invoke(gui);
            return screen == null ? "none" : screen.getClass().getName();
        } catch (ReflectiveOperationException | RuntimeException e) {
            return "unknown";
        }
    }
}
