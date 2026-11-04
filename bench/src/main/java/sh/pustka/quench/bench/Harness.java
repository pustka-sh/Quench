package sh.pustka.quench.bench;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Times Minecraft starting under each launch profile, as the spec's success metrics define it:
 * process start to the title screen (client) or to "Done" (server), median of several runs.
 * Profiles are launch specs written by Tongs, and every run gets the same probe agent, so
 * vanilla, Quench and later other loaders are measured the same way.
 *
 * <p>Usage: {@code Harness --spec <name>=<file> [--spec ...] --probe <jar> --out <dir>
 * [--runs 10] [--warmup 1] [--timeout 300] [--minecraft <version>] [--accept-eula] [--histograms] [--jvm-arg <arg>]...
 * [--online-services] [--cold]}
 */
public final class Harness {
    private static final String TITLE_SCREEN = "net.minecraft.client.gui.screens.TitleScreen";
    /** Where each loader keeps its caches inside the game directory; cold runs delete them all. */
    private static final List<String> LOADER_CACHES = List.of(".quench", ".fabric");

    private final Map<String, LaunchSpec> profiles;
    private final Path probe;
    private final Path runsDirectory;
    private final Duration timeout;
    private final boolean histograms;
    private final List<String> extraJvmArgs;
    private final boolean cold;

    private Harness(Map<String, LaunchSpec> profiles, Path probe, Path runsDirectory, Duration timeout, boolean histograms,
                    List<String> extraJvmArgs, boolean cold) {
        this.profiles = profiles;
        this.probe = probe;
        this.runsDirectory = runsDirectory;
        this.timeout = timeout;
        this.histograms = histograms;
        this.extraJvmArgs = extraJvmArgs;
        this.cold = cold;
    }

    public static void main(String[] args) throws Exception {
        Map<String, LaunchSpec> profiles = new LinkedHashMap<>();
        Path probe = null;
        Path out = null;
        int runs = 10;
        int warmup = 1;
        int timeoutSeconds = 300;
        String minecraft = "unknown";
        boolean acceptEula = false;
        boolean histograms = false;
        List<String> extraJvmArgs = new ArrayList<>();
        boolean onlineServices = false;
        boolean cold = false;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--spec" -> {
                    String[] spec = args[++i].split("=", 2);
                    profiles.put(spec[0], LaunchSpec.read(Path.of(spec[1])));
                }
                case "--probe" -> probe = Path.of(args[++i]);
                case "--out" -> out = Path.of(args[++i]);
                case "--runs" -> runs = Integer.parseInt(args[++i]);
                case "--warmup" -> warmup = Integer.parseInt(args[++i]);
                case "--timeout" -> timeoutSeconds = Integer.parseInt(args[++i]);
                case "--minecraft" -> minecraft = args[++i];
                case "--accept-eula" -> acceptEula = true;
                case "--histograms" -> histograms = true;
                case "--jvm-arg" -> extraJvmArgs.add(args[++i]);
                case "--online-services" -> onlineServices = true;
                case "--cold" -> cold = true;
                default -> throw new IllegalArgumentException("Unknown option " + args[i]);
            }
        }
        if (profiles.isEmpty() || probe == null || out == null) {
            throw new IllegalArgumentException("Usage: Harness --spec <name>=<file> ... --probe <jar> --out <dir>");
        }

        if (!onlineServices) {
            // The dev account can't sign in, so its profile lookups only wait on the network: from
            // tens of ms to over 3 s per run, which swamped every difference between loaders.
            // Pointing service discovery at a closed port makes them all fail at once instead.
            extraJvmArgs.addFirst("-Dminecraft.api.discovery.host=http://127.0.0.1:" + closedPort());
        }

        Path runsDirectory = out.resolve("runs");
        Files.createDirectories(runsDirectory);
        Harness harness = new Harness(profiles, probe, runsDirectory, Duration.ofSeconds(timeoutSeconds), histograms, extraJvmArgs, cold);
        for (Map.Entry<String, LaunchSpec> profile : profiles.entrySet()) {
            prepare(profile.getKey(), profile.getValue(), acceptEula);
        }

        System.out.printf("Benchmarking %s: %d warm-up and %d measured runs each, %s%n", String.join(", ", profiles.keySet()), warmup, runs,
                cold ? "cold (loader caches deleted before every run)" : "warm (loader caches kept)");
        // Warm-up runs fill the OS file cache and create the server worlds; they aren't measured
        for (int i = 1; i <= warmup; i++) {
            for (String profile : profiles.keySet()) {
                harness.run(profile, -i);
            }
        }
        // Profiles take turns, so anything that drifts during the benchmark affects them all alike
        List<Run> results = new ArrayList<>();
        for (int i = 1; i <= runs; i++) {
            for (String profile : profiles.keySet()) {
                results.add(harness.run(profile, i));
            }
        }

        Report.write(out, minecraft, warmup, runs, onlineServices, cold, profiles, results);
        System.out.println("Report: " + out.resolve("report.md"));
    }

    /** Deletes a directory and everything in it, if it exists. The previous run's game has exited, so nothing holds it open. */
    private static void deleteTree(Path directory) throws IOException {
        if (!Files.exists(directory)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    /** A local port nothing listens on: it was just free, so connecting to it is refused straight away. */
    private static int closedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    /** Gets a profile's game directory ready so every run starts from the same state. */
    private static void prepare(String name, LaunchSpec spec, boolean acceptEula) throws IOException {
        Path directory = Path.of(spec.workingDir());
        Files.createDirectories(directory);
        if (spec.isClient()) {
            // On a fresh game directory the first screen is accessibility onboarding, not the title screen
            Path options = directory.resolve("options.txt");
            if (!Files.exists(options)) {
                Files.writeString(options, "onboardAccessibility:false\n");
            }
            return;
        }
        Path eula = directory.resolve("eula.txt");
        if (!Files.exists(eula) || !Files.readString(eula).contains("eula=true")) {
            if (!acceptEula) {
                throw new IllegalStateException("The " + name + " server won't start until " + eula + " says eula=true. "
                        + "Pass --accept-eula (Gradle: -Pbench.acceptEula=true) to accept the Minecraft EULA, https://aka.ms/MinecraftEULA");
            }
            Files.writeString(eula, "#Accepted with --accept-eula for the Quench benchmark (https://aka.ms/MinecraftEULA)\neula=true\n");
        }
        Path properties = directory.resolve("server.properties");
        if (!Files.exists(properties)) {
            // The same seed gives every profile the same world; localhost avoids a firewall prompt
            Files.writeString(properties, "level-seed=quench-benchmark\nserver-ip=127.0.0.1\n");
        }
    }

    /** Launches one run and waits for the probe's result. A negative index is a warm-up run. */
    private Run run(String profile, int index) throws IOException, InterruptedException {
        LaunchSpec spec = profiles.get(profile);
        String label = profile + "-" + (index < 0 ? "warmup" + -index : String.valueOf(index));
        Path result = runsDirectory.resolve(label + ".json");
        Path log = runsDirectory.resolve(label + ".log");
        Files.deleteIfExists(result);
        if (cold) {
            for (String cache : LOADER_CACHES) {
                deleteTree(Path.of(spec.workingDir()).resolve(cache));
            }
        }

        List<String> command = new ArrayList<>();
        command.add(spec.java());
        command.addAll(spec.jvmArgs());
        // Diagnostic flags from --jvm-arg, applied to every profile alike
        command.addAll(extraJvmArgs);
        if (histograms) {
            // The probe always takes a histogram; this also writes it out, as <run>.json.histogram.txt
            command.add("-Dquench.probe.histogram=true");
        }
        command.add("-javaagent:" + probe.toAbsolutePath() + "=" + result.toAbsolutePath());
        command.add("-cp");
        command.add(String.join(File.pathSeparator, spec.classpath()));
        command.add(spec.mainClass());
        command.addAll(spec.args());

        Process process = new ProcessBuilder(command)
                .directory(new File(spec.workingDir()))
                .redirectErrorStream(true)
                .redirectOutput(log.toFile())
                .start();
        // The server reads commands from stdin; with nothing to send, give it end-of-input
        process.getOutputStream().close();

        String failure = null;
        JsonObject values = null;
        if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
            process.destroyForcibly().waitFor();
            failure = "timed out after " + timeout.toSeconds() + " s; see " + log;
        } else if (!Files.exists(result)) {
            failure = "exited with code " + process.exitValue() + " before reaching its marker; see " + log;
        } else {
            values = JsonParser.parseString(Files.readString(result)).getAsJsonObject();
            String screen = values.get("screen").isJsonNull() ? null : values.get("screen").getAsString();
            if (spec.isClient() && !TITLE_SCREEN.equals(screen)) {
                failure = "finished loading on " + screen + " instead of the title screen";
            }
        }

        Run run = new Run(profile, spec.side(), index, failure == null ? values : null, failure);
        if (failure != null) {
            System.out.printf("  %-16s %s%n", label, "FAILED: " + failure);
        } else {
            System.out.printf("  %-16s %6.2f s to %s, %6.1f MB live heap%n", label, run.value("startToMarkMs") / 1000,
                    spec.isClient() ? "title screen" : "Done", run.value("liveHeapBytes") / (1024 * 1024));
        }
        return run;
    }
}
