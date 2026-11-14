package sh.pustka.quench.bench.probe;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.instrument.Instrumentation;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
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
    /**
     * For in-game runs, how many seconds to play once the world has loaded, from
     * {@code -Dquench.probe.world}; 0 for startup runs, which end at the title screen.
     */
    static final int WORLD_SECONDS = Integer.getInteger("quench.probe.world", 0);
    /**
     * Commands to run once in the world, separated by ';', from {@code -Dquench.probe.worldCommands}:
     * the run that first generates the benchmark world uses them to fix its game rules.
     */
    private static final String WORLD_COMMANDS = System.getProperty("quench.probe.worldCommands", "");
    /**
     * Milliseconds quick play waits before joining the world, from {@code -Dquench.probe.joinDelay}:
     * for testing how the timing of the join changes the game's compiled code, and its ticks.
     */
    private static final long JOIN_DELAY_MS = Long.getLong("quench.probe.joinDelay", 0);
    /**
     * Seconds into the world at which the probe runs one full garbage collection, from
     * {@code -Dquench.probe.gcAt}: for testing how the heap's layout after loading affects ticks.
     */
    private static final double GC_AT_SECONDS = Double.parseDouble(System.getProperty("quench.probe.gcAt", "0"));
    private static final AtomicBoolean MARKED = new AtomicBoolean();
    /** Milliseconds from process start to each startup phase, in the order they happened. */
    private static final Map<String, Long> PHASES = Collections.synchronizedMap(new LinkedHashMap<>());
    private static Path output;
    private static long processStart;

    // In-game runs. Frames are recorded on the render thread and ticks on the server thread
    private static volatile boolean inWorld;
    private static long worldStartNanos;
    private static long lastFrameNanos;
    private static long cpuAtJoinNanos;
    private static final List<Long> FRAME_NANOS = new ArrayList<>();
    private static final List<Long> TICK_NANOS = Collections.synchronizedList(new ArrayList<>());
    /**
     * Each tick's start, from the moment the world loading screen closed, and its length, both in
     * nanoseconds, and every 200th tick the server's entity count: with
     * {@code -Dquench.probe.ticks=true} they're written to {@code <run>.json.ticks.csv}, for
     * comparing tick times over the run.
     */
    private static final List<long[]> TICK_LOG = Collections.synchronizedList(new ArrayList<>());
    private static final boolean TICKS_LOGGED = Boolean.getBoolean("quench.probe.ticks");
    /**
     * The server thread's CPU cycles, from Windows' {@code QueryThreadCycleTime}, logged per tick
     * with the ticks: unlike the tick's length, they don't count time the thread waited for a core
     * or ran at a lower clock. Null where there's no such counter.
     */
    private static final MethodHandle THREAD_CYCLES = threadCycleCounter();
    /** Windows' {@code GetCurrentProcessorNumber}, for logging which processor ticks and frames run on; null elsewhere. */
    private static final MethodHandle PROCESSOR_NUMBER = processorNumber();
    /** The processor the render thread ran its latest frame on. */
    private static volatile int renderProcessor = -1;
    /** Where {@code QueryThreadCycleTime} writes; only the server thread reads it, in its ticks. */
    private static final MemorySegment CYCLES_OUT = THREAD_CYCLES == null ? null : Arena.global().allocate(ValueLayout.JAVA_LONG);
    private static long tickStartNanos;
    private static long tickStartCycles;
    /** With {@code -Dquench.probe.phases=true}, each tick's parts are timed too, and logged with the ticks. */
    static final boolean PHASES_TIMED = Boolean.getBoolean("quench.probe.phases");
    /** The parts of a tick, in the order they're logged. */
    private static final String[] PHASE_NAMES = {"chunkCache", "chunkTicks", "chunkMap", "entities", "blockEntities", "network"};
    private static final long[] phaseStarts = new long[PHASE_NAMES.length];
    private static final long[] phaseNanos = new long[PHASE_NAMES.length];
    private static Thread serverThread;
    private static Field playerField;
    private static Method setYRot;
    private static Method setXRot;
    private static Field yRotO;
    private static Field xRotO;
    private static boolean cameraBroken;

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
        if ("quickPlay".equals(name) && WORLD_SECONDS > 0) {
            reportIfStuck();
            if (JOIN_DELAY_MS > 0) {
                // Holds the client on the loading screen before it joins; the world load measured includes this
                try {
                    Thread.sleep(JOIN_DELAY_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    /**
     * If an in-game run still isn't in the world 40 s after quick play starts, logs what the client
     * is waiting on, which a thread dump doesn't show: the loading overlay's state, the screen, and
     * whether the integrated server is ready.
     */
    private static void reportIfStuck() {
        Thread.ofPlatform().daemon().name("probe-stuck-check").start(() -> {
            try {
                Thread.sleep(40_000);
                if (inWorld || MARKED.get() || PHASES.containsKey("worldJoined")) {
                    return;
                }
                Class<?> minecraftClass = Class.forName("net.minecraft.client.Minecraft", false, findGameLoader());
                Object minecraft = minecraftClass.getMethod("getInstance").invoke(null);
                Object gui = minecraftClass.getField("gui").get(minecraft);
                Object overlay = gui.getClass().getMethod("overlay").invoke(gui);
                Object screen = gui.getClass().getMethod("screen").invoke(gui);
                Object server = minecraftClass.getMethod("getSingleplayerServer").invoke(minecraft);
                StringBuilder report = new StringBuilder("[probe] not in the world 40 s after quick play. ");
                report.append("Phases: ").append(phasesJson()).append(". Screen: ").append(screen == null ? "none" : screen.getClass().getName());
                report.append(". Server ready: ").append(server == null ? "no server" : server.getClass().getMethod("isReady").invoke(server));
                report.append(". Overlay: ").append(overlay == null ? "none" : describe(overlay));
                System.err.println(report);
            } catch (Throwable t) {
                System.err.println("[probe] stuck check failed: " + t);
            }
        });
    }

    /** An object's class and every field it declares, with their values. */
    private static String describe(Object object) throws IllegalAccessException {
        StringBuilder text = new StringBuilder(object.getClass().getName()).append(" {");
        for (Field field : object.getClass().getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            Object value = field.get(object);
            text.append(' ').append(field.getName()).append('=').append(value instanceof Number || value instanceof Boolean || value == null
                    ? String.valueOf(value) : value.getClass().getName());
        }
        return text.append(" } at ").append(System.currentTimeMillis()).append(" ms, nanos ").append(System.nanoTime()).toString();
    }

    /** The loader of Minecraft's classes: the main thread's context loader under every loader here. */
    private static ClassLoader findGameLoader() {
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (thread.getName().equals("Render thread") && thread.getContextClassLoader() != null) {
                return thread.getContextClassLoader();
            }
        }
        return ClassLoader.getSystemClassLoader();
    }

    /**
     * Called from LoadingOverlay right after it removes itself, once the screen below is fully
     * visible. That ends a startup run; an in-game run goes on into the world.
     */
    public static void loadingOverlayClosed(Object overlay) {
        if (WORLD_SECONDS > 0) {
            phase("overlayClosed");
            return;
        }
        mark("title_screen", currentScreen(overlay), "");
    }

    /** Called from DedicatedServer.initServer with its (boxed) result, just after "Done" is logged. */
    public static void serverStarted(Object started) {
        if (Boolean.TRUE.equals(started)) {
            mark("server_ready", null, "");
        }
    }

    /** Called as the world loading screen closes, when the player is in the world: in-game runs start measuring. */
    public static void worldJoined(Object screen) {
        phase("worldJoined");
        if (WORLD_SECONDS <= 0 || inWorld || MARKED.get()) {
            return;
        }
        cpuAtJoinNanos = cpuNanos();
        worldStartNanos = System.nanoTime();
        lastFrameNanos = worldStartNanos;
        inWorld = true;
        if (!WORLD_COMMANDS.isBlank()) {
            runCommands(screen);
        }
        if (GC_AT_SECONDS > 0) {
            // A full collection, on a thread of its own so no game thread waits for it
            Thread.ofPlatform().daemon().name("probe-gc").start(() -> {
                try {
                    Thread.sleep((long) (GC_AT_SECONDS * 1000));
                    System.gc();
                    System.err.println("[probe] full GC done " + GC_AT_SECONDS + " s into the world");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
    }

    /** Runs {@link #WORLD_COMMANDS} on the integrated server's thread, as its console would. */
    private static void runCommands(Object gameObject) {
        try {
            Class<?> minecraftClass = Class.forName("net.minecraft.client.Minecraft", false, gameObject.getClass().getClassLoader());
            Object minecraft = minecraftClass.getMethod("getInstance").invoke(null);
            Object server = minecraftClass.getMethod("getSingleplayerServer").invoke(minecraft);
            Runnable commands = () -> {
                try {
                    Object dispatcher = server.getClass().getMethod("getCommands").invoke(server);
                    Object source = server.getClass().getMethod("createCommandSourceStack").invoke(server);
                    Method perform = dispatcher.getClass().getMethod("performPrefixedCommand", source.getClass(), String.class);
                    for (String command : WORLD_COMMANDS.split(";")) {
                        perform.invoke(dispatcher, source, command.strip());
                    }
                    System.err.println("[probe] ran " + WORLD_COMMANDS);
                } catch (ReflectiveOperationException | RuntimeException e) {
                    System.err.println("[probe] couldn't run the world's commands: " + e);
                }
            };
            server.getClass().getMethod("execute", Runnable.class).invoke(server, commands);
        } catch (ReflectiveOperationException | RuntimeException e) {
            System.err.println("[probe] couldn't reach the integrated server to run commands: " + e);
        }
    }

    /**
     * Called as each frame starts, from {@code Minecraft.runTick}. In the world it records how long
     * the last frame took and turns the camera, a full circle over the run, so every run renders
     * the same views; once the time is up it records the results.
     */
    public static void frame(Object minecraft) {
        if (!inWorld) {
            return;
        }
        if (PROCESSOR_NUMBER != null) {
            renderProcessor = processor();
        }
        long now = System.nanoTime();
        FRAME_NANOS.add(now - lastFrameNanos);
        lastFrameNanos = now;
        double elapsed = (now - worldStartNanos) / 1e9;
        turnCamera(minecraft, (float) (360 * Math.min(elapsed, WORLD_SECONDS) / WORLD_SECONDS));
        if (elapsed >= WORLD_SECONDS) {
            finishWorld(minecraft, now);
        }
    }

    /** Called as the integrated server starts a tick. */
    public static void tickStart(Object server) {
        serverThread = Thread.currentThread();
        Arrays.fill(phaseNanos, 0);
        tickStartNanos = inWorld ? System.nanoTime() : 0;
        tickStartCycles = TICKS_LOGGED && inWorld ? threadCycles() : -1;
    }

    /** Called as the integrated server finishes a tick: its time is that tick's milliseconds per tick. */
    public static void tickEnd(Object server) {
        long start = tickStartNanos;
        if (inWorld && start != 0) {
            long length = System.nanoTime() - start;
            long cycles = TICKS_LOGGED && tickStartCycles >= 0 ? threadCycles() - tickStartCycles : -1;
            TICK_NANOS.add(length);
            // Every 200th tick also counts the server's entities, on its own thread, after the tick
            long entities = TICKS_LOGGED && TICK_LOG.size() % 200 == 0 ? countEntities(server) : -1;
            long[] row = new long[6 + PHASE_NAMES.length];
            row[0] = start - worldStartNanos;
            row[1] = length;
            row[2] = entities;
            row[3] = cycles;
            System.arraycopy(phaseNanos, 0, row, 4, PHASE_NAMES.length);
            row[4 + PHASE_NAMES.length] = PROCESSOR_NUMBER == null ? -1 : processor();
            row[5 + PHASE_NAMES.length] = renderProcessor;
            TICK_LOG.add(row);
        }
    }

    /** {@code QueryThreadCycleTime} for the calling thread, taking where to write the count, or null off Windows or if it can't be found. */
    private static MethodHandle threadCycleCounter() {
        if (!TICKS_LOGGED || !System.getProperty("os.name", "").startsWith("Windows")) {
            return null;
        }
        try {
            Linker linker = Linker.nativeLinker();
            SymbolLookup kernel32 = SymbolLookup.libraryLookup("kernel32", Arena.global());
            MethodHandle currentThread = linker.downcallHandle(kernel32.find("GetCurrentThread").orElseThrow(), FunctionDescriptor.of(ValueLayout.ADDRESS));
            MethodHandle query = linker.downcallHandle(kernel32.find("QueryThreadCycleTime").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            // A pseudo-handle that always means whichever thread uses it
            MemorySegment self = (MemorySegment) currentThread.invokeExact();
            return MethodHandles.insertArguments(query, 0, self);
        } catch (Throwable t) {
            System.err.println("[probe] no thread cycle counts: " + t);
            return null;
        }
    }

    // The parts of a server tick, timed on the server thread only: the client ticks its own level's
    // entities and block entities through the same methods
    public static void chunkCacheStart(Object owner) {
        phaseStart(0);
    }

    public static void chunkCacheEnd(Object owner) {
        phaseEnd(0);
    }

    public static void chunkTicksStart(Object owner) {
        phaseStart(1);
    }

    public static void chunkTicksEnd(Object owner) {
        phaseEnd(1);
    }

    public static void chunkMapStart(Object owner) {
        phaseStart(2);
    }

    public static void chunkMapEnd(Object owner) {
        phaseEnd(2);
    }

    public static void entitiesStart(Object owner) {
        phaseStart(3);
    }

    public static void entitiesEnd(Object owner) {
        phaseEnd(3);
    }

    public static void blockEntitiesStart(Object owner) {
        phaseStart(4);
    }

    public static void blockEntitiesEnd(Object owner) {
        phaseEnd(4);
    }

    public static void networkStart(Object owner) {
        phaseStart(5);
    }

    public static void networkEnd(Object owner) {
        phaseEnd(5);
    }

    private static void phaseStart(int phase) {
        if (inWorld && Thread.currentThread() == serverThread) {
            phaseStarts[phase] = System.nanoTime();
        }
    }

    private static void phaseEnd(int phase) {
        if (inWorld && Thread.currentThread() == serverThread && phaseStarts[phase] != 0) {
            phaseNanos[phase] += System.nanoTime() - phaseStarts[phase];
            phaseStarts[phase] = 0;
        }
    }

    private static MethodHandle processorNumber() {
        if (!TICKS_LOGGED || !System.getProperty("os.name", "").startsWith("Windows")) {
            return null;
        }
        try {
            SymbolLookup kernel32 = SymbolLookup.libraryLookup("kernel32", Arena.global());
            return Linker.nativeLinker().downcallHandle(kernel32.find("GetCurrentProcessorNumber").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT));
        } catch (Throwable t) {
            System.err.println("[probe] no processor numbers: " + t);
            return null;
        }
    }

    /** The processor the calling thread is running on, or -1. */
    private static int processor() {
        try {
            return (int) PROCESSOR_NUMBER.invokeExact();
        } catch (Throwable t) {
            return -1;
        }
    }

    /** The calling thread's CPU cycles so far, or -1. */
    private static long threadCycles() {
        if (THREAD_CYCLES == null) {
            return -1;
        }
        try {
            int succeeded = (int) THREAD_CYCLES.invokeExact(CYCLES_OUT);
            return succeeded != 0 ? CYCLES_OUT.get(ValueLayout.JAVA_LONG, 0) : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** The entities in all of the server's levels, or -1 if they can't be counted. */
    private static long countEntities(Object server) {
        try {
            long count = 0;
            for (Object level : (Iterable<?>) server.getClass().getMethod("getAllLevels").invoke(server)) {
                for (Object ignored : (Iterable<?>) level.getClass().getMethod("getAllEntities").invoke(level)) {
                    count++;
                }
            }
            return count;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return -1;
        }
    }

    /** Faces the player along the horizon at the given yaw, for this frame and the one it's blended from. */
    private static void turnCamera(Object minecraft, float yaw) {
        if (cameraBroken) {
            return;
        }
        try {
            if (playerField == null) {
                playerField = minecraft.getClass().getField("player");
                Class<?> entity = Class.forName("net.minecraft.world.entity.Entity", false, minecraft.getClass().getClassLoader());
                setYRot = entity.getMethod("setYRot", float.class);
                setXRot = entity.getMethod("setXRot", float.class);
                yRotO = entity.getField("yRotO");
                xRotO = entity.getField("xRotO");
            }
            Object player = playerField.get(minecraft);
            if (player != null) {
                setYRot.invoke(player, yaw);
                yRotO.setFloat(player, yaw);
                setXRot.invoke(player, 0f);
                xRotO.setFloat(player, 0f);
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            // The run still measures frames, just from wherever the player looks
            cameraBroken = true;
            System.err.println("[probe] couldn't turn the camera: " + e);
        }
    }

    /** The results of an in-game run, as extra JSON fields. */
    private static void finishWorld(Object minecraft, long now) {
        inWorld = false;
        double seconds = (now - worldStartNanos) / 1e9;
        long cpu = cpuNanos() - cpuAtJoinNanos;
        List<Long> frames = new ArrayList<>(FRAME_NANOS);
        Collections.sort(frames);
        List<Long> ticks;
        synchronized (TICK_NANOS) {
            ticks = new ArrayList<>(TICK_NANOS);
        }
        Collections.sort(ticks);
        // The slowest 1% of frames, as frames per second: what stutter feels like
        int slowest = Math.max(1, frames.size() / 100);
        double slowestMs = frames.subList(frames.size() - slowest, frames.size()).stream().mapToLong(Long::longValue).average().orElse(Double.NaN) / 1e6;
        Long joined = PHASES.get("worldJoined");
        Long quickPlay = PHASES.get("quickPlay");
        String json = ",\"worldSeconds\":" + round(seconds)
                + ",\"worldJoinMs\":" + (joined == null ? -1 : joined)
                + ",\"worldLoadMs\":" + (joined == null || quickPlay == null ? -1 : joined - quickPlay)
                + ",\"frames\":" + frames.size()
                + ",\"fps\":" + round(frames.size() / seconds)
                + ",\"onePercentLowFps\":" + round(1000 / slowestMs)
                + ",\"frameMsP50\":" + round(percentile(frames, 50) / 1e6)
                + ",\"frameMsP99\":" + round(percentile(frames, 99) / 1e6)
                + ",\"ticks\":" + ticks.size()
                + ",\"msptAvg\":" + round(ticks.stream().mapToLong(Long::longValue).average().orElse(Double.NaN) / 1e6)
                + ",\"msptP95\":" + round(percentile(ticks, 95) / 1e6)
                + ",\"msptMax\":" + round(ticks.isEmpty() ? Double.NaN : ticks.getLast() / 1e6)
                + ",\"cpuInWorldMs\":" + (cpu / 1_000_000);
        mark("world", currentScreen(minecraft), json);
    }

    private static double percentile(List<Long> sorted, int percent) {
        return sorted.isEmpty() ? Double.NaN : sorted.get(Math.min(sorted.size() - 1, (int) Math.ceil(sorted.size() * percent / 100.0) - 1));
    }

    /** Two decimals, or -1 for a value there's nothing to measure for. */
    private static String round(double value) {
        return Double.isFinite(value) ? String.format(Locale.ROOT, "%.2f", value) : "-1";
    }

    private static long cpuNanos() {
        return ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os ? os.getProcessCpuTime() : -1;
    }

    private static void mark(String event, String screen, String extraJson) {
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
                + extraJson
                + "}";
        try {
            Files.writeString(output, json);
            if (Boolean.getBoolean("quench.probe.histogram")) {
                Files.writeString(output.resolveSibling(output.getFileName() + ".histogram.txt"), histogram);
            }
            if (Boolean.getBoolean("quench.probe.ticks")) {
                StringBuilder csv = new StringBuilder("startNanos,lengthNanos,entities,cycles");
                if (PHASES_TIMED) {
                    for (String phase : PHASE_NAMES) {
                        csv.append(',').append(phase).append("Nanos");
                    }
                }
                csv.append(",serverCpu,renderCpu").append('\n');
                synchronized (TICK_LOG) {
                    for (long[] tick : TICK_LOG) {
                        csv.append(tick[0]).append(',').append(tick[1])
                                .append(',').append(tick[2] < 0 ? "" : Long.toString(tick[2]))
                                .append(',').append(tick[3] < 0 ? "" : Long.toString(tick[3]));
                        if (PHASES_TIMED) {
                            for (int i = 4; i < 4 + PHASE_NAMES.length; i++) {
                                csv.append(',').append(tick[i]);
                            }
                        }
                        csv.append(',').append(tick[4 + PHASE_NAMES.length]).append(',').append(tick[5 + PHASE_NAMES.length]).append('\n');
                    }
                }
                Files.writeString(output.resolveSibling(output.getFileName() + ".ticks.csv"), csv);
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

    /**
     * The class of the screen showing, or "none" in the world with no screen open, so the harness
     * can reject runs that stopped somewhere else. Any game object finds the game's classes.
     */
    private static String currentScreen(Object gameObject) {
        try {
            Class<?> minecraft = Class.forName("net.minecraft.client.Minecraft", false, gameObject.getClass().getClassLoader());
            Object instance = minecraft.getMethod("getInstance").invoke(null);
            Object gui = minecraft.getField("gui").get(instance);
            Object screen = gui.getClass().getMethod("screen").invoke(gui);
            return screen == null ? "none" : screen.getClass().getName();
        } catch (ReflectiveOperationException | RuntimeException e) {
            return "unknown";
        }
    }
}
