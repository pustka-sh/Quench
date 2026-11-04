package sh.pustka.quench.bench.probe;

import java.io.IOException;
import java.lang.instrument.Instrumentation;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.management.JMException;
import javax.management.MBeanServer;
import javax.management.ObjectName;

/**
 * Java agent the harness attaches to every benchmarked game, whichever loader runs it. When
 * the game reaches its marker (title screen or server ready) it records how long the process
 * took and what it used, writes one JSON object to the file named in the agent arguments,
 * and exits the game normally.
 *
 * <p>Game code calls the static methods here through {@link ProbeTransformer}, by reflection
 * through the system class loader, which loaded this agent.
 */
public final class Probe {
    private static final AtomicBoolean MARKED = new AtomicBoolean();
    /** Milliseconds from process start to each startup phase, in the order they happened. */
    private static final Map<String, Long> PHASES = Collections.synchronizedMap(new LinkedHashMap<>());
    private static Path output;
    private static long processStart;

    private Probe() {
    }

    public static void premain(String arguments, Instrumentation instrumentation) {
        if (arguments == null || arguments.isBlank()) {
            throw new IllegalArgumentException("The probe needs an output file: -javaagent:probe.jar=<file>");
        }
        output = Path.of(arguments);
        processStart = ProcessHandle.current().info().startInstant().map(Instant::toEpochMilli).orElse(-1L);
        instrumentation.addTransformer(new ProbeTransformer());
    }

    /** Called at points along startup; only the first time each phase is reached counts. */
    public static void phase(Object name) {
        if (processStart >= 0) {
            PHASES.putIfAbsent((String) name, System.currentTimeMillis() - processStart);
        }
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
        // Times and CPU are read before the histogram's GC below, which would otherwise add to them
        long now = System.currentTimeMillis();
        long uptime = ManagementFactory.getRuntimeMXBean().getUptime();
        long cpuNanos = ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os
                ? os.getProcessCpuTime() : -1;
        long classes = ManagementFactory.getClassLoadingMXBean().getTotalLoadedClassCount();

        // The live set comes from a class histogram, which runs a full GC and counts what survives.
        // MemoryMXBean's "used" after System.gc() isn't that: under ZGC it counts heap pages in
        // use, which swung by tens of MB between identical runs.
        String histogram;
        try {
            histogram = classHistogram();
        } catch (JMException e) {
            histogram = "";
            e.printStackTrace();
        }
        MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        MemoryUsage nonHeap = ManagementFactory.getMemoryMXBean().getNonHeapMemoryUsage();

        String json = "{"
                + "\"event\":\"" + event + "\","
                + "\"screen\":" + (screen == null ? "null" : "\"" + screen + "\"") + ","
                + "\"startToMarkMs\":" + (processStart < 0 ? -1 : now - processStart) + ","
                + "\"jvmUptimeMs\":" + uptime + ","
                + "\"cpuTimeMs\":" + (cpuNanos < 0 ? -1 : cpuNanos / 1_000_000) + ","
                + "\"loadedClasses\":" + classes + ","
                + "\"phases\":" + phasesJson() + ","
                + "\"liveHeapBytes\":" + liveBytes(histogram) + ","
                + "\"heapCommittedBytes\":" + heap.getCommitted() + ","
                + "\"nonHeapUsedBytes\":" + nonHeap.getUsed() + ","
                + "\"javaVersion\":\"" + System.getProperty("java.version") + "\""
                + "}";
        try {
            Files.writeString(output, json);
            if (Boolean.getBoolean("quench.probe.histogram")) {
                Files.writeString(output.resolveSibling(output.getFileName() + ".histogram.txt"), histogram);
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
        exit();
    }

    /**
     * Ends the game the way a player quitting does, so shutdown hooks run: loaders save caches
     * there, like Quench's transform cache, and the next run should find them. Everything is
     * already measured, so the shutdown's own time doesn't count.
     *
     * <p>The exit runs on its own thread because a shutdown hook may wait for the thread that
     * called it (the server's waits for the server thread to stop). A watchdog halts the process
     * if shutting down hangs.
     */
    private static void exit() {
        Thread watchdog = new Thread(() -> {
            try {
                Thread.sleep(30_000);
            } catch (InterruptedException ignored) {
                // Halting anyway
            }
            Runtime.getRuntime().halt(0);
        }, "probe-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
        new Thread(() -> System.exit(0), "probe-exit").start();
    }

    /**
     * Live objects per class, as {@code jcmd <pid> GC.class_histogram} prints them, for finding
     * what a loader adds to the heap. It runs its own full GC first.
     */
    private static String classHistogram() throws JMException {
        MBeanServer server = ManagementFactory.getPlatformMBeanServer();
        Object result = server.invoke(new ObjectName("com.sun.management:type=DiagnosticCommand"), "gcClassHistogram",
                new Object[] {new String[0]}, new String[] {String[].class.getName()});
        return (String) result;
    }

    private static String phasesJson() {
        synchronized (PHASES) {
            StringBuilder json = new StringBuilder("{");
            PHASES.forEach((name, ms) -> json.append(json.length() > 1 ? "," : "").append('"').append(name).append("\":").append(ms));
            return json.append('}').toString();
        }
    }

    /** The bytes on the histogram's closing "Total <instances> <bytes>" line, or -1 if it's missing. */
    private static long liveBytes(String histogram) {
        for (String line : histogram.lines().toList().reversed()) {
            String[] parts = line.trim().split("\\s+");
            if (parts.length == 3 && parts[0].equals("Total")) {
                return Long.parseLong(parts[2]);
            }
        }
        return -1;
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
