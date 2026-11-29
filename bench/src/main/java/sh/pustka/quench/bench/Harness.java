package sh.pustka.quench.bench;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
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
 * <p>With {@code --world <seconds>}, client runs go on into a singleplayer world instead and play
 * it for that long: see {@link #worldSpec}.
 *
 * <p>Measured runs go in rounds of one run per profile. Within each round the profiles go in a
 * random order from {@code --seed}, so no profile always runs right after another one or first in
 * a round; {@code --order fixed} keeps them in the order given.
 *
 * <p>Usage: {@code Harness --spec <name>=<file> [--spec ...] --probe <jar> --out <dir>
 * [--runs 10] [--warmup 1] [--timeout 300] [--minecraft <version>] [--accept-eula] [--histograms] [--jvm-arg <arg>]...
 * [--online-services] [--cold] [--world <seconds> --world-template <dir> --world-cache <dir>]
 * [--order shuffled|fixed] [--seed <number>] [--revision <text>]}
 */
public final class Harness {
    private static final String TITLE_SCREEN = "net.minecraft.client.gui.screens.TitleScreen";
    /** Where each loader keeps its caches inside the game directory; cold runs delete them all. */
    private static final List<String> LOADER_CACHES = List.of(".quench", ".fabric");
    /** The world in-game runs play, under each profile's saves folder. */
    private static final String WORLD_NAME = "quench-benchmark";
    /** How long the run that first generates the world plays, so the terrain in view is all there. */
    private static final int WORLD_GENERATION_SECONDS = 60;
    /**
     * Commands the generating run makes once in the world. Nothing changes the workload at random
     * any more: no time of day passing, no weather, no mobs spawning. Every profile's copy of the
     * world then keeps the same mobs and the same light, so ticks can be compared.
     */
    private static final List<String> WORLD_SETUP = List.of(
            "gamerule advance_time false", "time set noon",
            "gamerule advance_weather false", "weather clear",
            "gamerule spawn_mobs false", "gamerule spawn_monsters false", "gamerule spawn_patrols false",
            "gamerule spawn_phantoms false", "gamerule spawn_wandering_traders false");
    /** Written beside the kept world; a world kept by an older setup is generated again. */
    private static final String WORLD_SETUP_VERSION = "2: fixed time and weather, no random spawning";
    /**
     * Settings for in-game runs: frames as fast as the machine renders them, no pausing or slowing
     * down when the window loses focus, nothing that varies from run to run like music and tutorial
     * hints, and vanilla's default view and simulation distances spelled out.
     */
    private static final Map<String, String> WORLD_OPTIONS = linkedMap(
            "onboardAccessibility", "false",
            "enableVsync", "false",
            "maxFps", "260",
            "inactivityFpsLimit", "\"minimized\"",
            "pauseOnLostFocus", "false",
            "renderDistance", "12",
            "simulationDistance", "12",
            "fullscreen", "false",
            "tutorialStep", "none",
            "narrator", "0",
            "soundCategory_music", "0.0");

    private final Map<String, LaunchSpec> profiles;
    private final Path probe;
    private final Path runsDirectory;
    private final Duration timeout;
    private final boolean histograms;
    private final List<String> extraJvmArgs;
    private final boolean cold;
    private final int worldSeconds;
    /** How many runs this session has launched, warm-ups included. */
    private int launched;

    private Harness(Map<String, LaunchSpec> profiles, Path probe, Path runsDirectory, Duration timeout, boolean histograms,
                    List<String> extraJvmArgs, boolean cold, int worldSeconds) {
        this.profiles = profiles;
        this.probe = probe;
        this.runsDirectory = runsDirectory;
        this.timeout = timeout;
        this.histograms = histograms;
        this.extraJvmArgs = extraJvmArgs;
        this.cold = cold;
        this.worldSeconds = worldSeconds;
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
        int worldSeconds = 0;
        Path worldTemplate = null;
        Path worldCache = null;
        boolean shuffled = true;
        long seed = new Random().nextLong();
        String revision = "unknown";
        Map<String, List<String>> variants = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--spec" -> {
                    String[] spec = args[++i].split("=", 2);
                    profiles.put(spec[0], LaunchSpec.read(Path.of(spec[1])));
                }
                case "--variant" -> {
                    String[] variant = args[++i].split("=", 2);
                    if (variant.length != 2 || variant[0].isBlank() || variant[1].isBlank()) {
                        throw new IllegalArgumentException("--variant takes <name>=<JVM flags>, not " + args[i]);
                    }
                    variants.put(variant[0].strip(), List.of(variant[1].strip().split("\\s+")));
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
                case "--world" -> worldSeconds = Integer.parseInt(args[++i]);
                case "--world-template" -> worldTemplate = Path.of(args[++i]);
                case "--world-cache" -> worldCache = Path.of(args[++i]);
                case "--order" -> shuffled = switch (args[++i]) {
                    case "shuffled" -> true;
                    case "fixed" -> false;
                    default -> throw new IllegalArgumentException("--order is shuffled or fixed, not " + args[i]);
                };
                case "--seed" -> seed = Long.parseLong(args[++i]);
                case "--revision" -> revision = args[++i];
                default -> throw new IllegalArgumentException("Unknown option " + args[i]);
            }
        }
        if (profiles.isEmpty() || probe == null || out == null) {
            throw new IllegalArgumentException("Usage: Harness --spec <name>=<file> ... --probe <jar> --out <dir>");
        }
        withVariants(profiles, variants);
        Map<String, LaunchSpec> usualSpecs = new LinkedHashMap<>(profiles);
        if (worldSeconds > 0) {
            if (worldTemplate == null || worldCache == null) {
                throw new IllegalArgumentException("In-game runs need --world-template <dir> and --world-cache <dir>");
            }
            for (Map.Entry<String, LaunchSpec> profile : profiles.entrySet()) {
                if (!profile.getValue().isClient()) {
                    throw new IllegalArgumentException("In-game runs need client profiles, and " + profile.getKey() + " is a server");
                }
                profile.setValue(worldSpec(profile.getValue()));
            }
        }

        if (!onlineServices) {
            // The dev account can't sign in, so its profile lookups only wait on the network: from
            // tens of ms to over 3 s per run, which swamped every difference between loaders.
            // Pointing service discovery at a closed port makes them all fail at once instead.
            extraJvmArgs.addFirst("-Dminecraft.api.discovery.host=http://127.0.0.1:" + closedPort());
        }

        Path runsDirectory = out.resolve("runs");
        Files.createDirectories(runsDirectory);
        Harness harness = new Harness(profiles, probe, runsDirectory, Duration.ofSeconds(timeoutSeconds), histograms, extraJvmArgs, cold,
                worldSeconds);
        for (Map.Entry<String, LaunchSpec> profile : profiles.entrySet()) {
            prepare(profile.getKey(), profile.getValue(), acceptEula);
        }
        if (worldSeconds > 0) {
            for (Map.Entry<String, LaunchSpec> profile : profiles.entrySet()) {
                Path directory = Path.of(profile.getValue().workingDir());
                syncMods(Path.of(usualSpecs.get(profile.getKey()).workingDir()), directory);
                setOptions(directory.resolve("options.txt"), WORLD_OPTIONS);
            }
            harness.ensureBaseWorld(worldTemplate, worldCache);
            // Every profile starts the session from the same world, at the same spot
            for (String profile : profiles.keySet()) {
                Path world = harness.savesOf(profile).resolve(WORLD_NAME);
                deleteTree(world);
                copyWorld(worldCache, world);
            }
        }

        System.out.printf("Benchmarking %s: %d warm-up and %d measured runs each, %s%s, %s%n", String.join(", ", profiles.keySet()), warmup, runs,
                cold ? "cold (loader caches deleted before every run)" : "warm (loader caches kept)",
                worldSeconds > 0 ? ", playing " + worldSeconds + " s in the world" : "",
                shuffled ? "profiles in a random order each round (seed " + seed + ")" : "profiles in a fixed order");
        // Everything a reader of results.json needs to know about the conditions, recorded before any run
        JsonObject session = new JsonObject();
        session.addProperty("startedAt", Instant.now().toString());
        session.addProperty("revision", revision);
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("runs", runs);
        options.put("warmup", warmup);
        options.put("timeoutSeconds", timeoutSeconds);
        options.put("cold", cold);
        options.put("worldSeconds", worldSeconds);
        options.put("onlineServices", onlineServices);
        options.put("order", shuffled ? "shuffled" : "fixed");
        options.put("seed", seed);
        options.put("extraJvmArgs", extraJvmArgs);
        options.put("variants", variants);
        session.add("options", Environment.options(options));
        session.add("machine", Environment.machine());
        JsonObject launchedProfiles = new JsonObject();
        profiles.forEach((name, spec) -> launchedProfiles.add(name, Environment.profile(spec)));
        session.add("profiles", launchedProfiles);

        // Warm-up runs fill the OS file cache and create the server worlds; they aren't measured
        for (int i = 1; i <= warmup; i++) {
            for (String profile : profiles.keySet()) {
                harness.run(profile, -i);
            }
        }
        // Profiles take turns, so anything that drifts during the benchmark affects them all alike,
        // in a new random order each round, so none always follows another
        Random order = new Random(seed);
        List<Run> results = new ArrayList<>();
        for (int i = 1; i <= runs; i++) {
            List<String> round = new ArrayList<>(profiles.keySet());
            if (shuffled) {
                Collections.shuffle(round, order);
            }
            for (String profile : round) {
                results.add(harness.run(profile, i));
            }
        }
        session.addProperty("finishedAt", Instant.now().toString());

        Report.write(out, minecraft, warmup, runs, onlineServices, cold, worldSeconds, profiles, results, session);
        System.out.println("Report: " + out.resolve("report.md"));
    }

    /**
     * Adds each profile again for each variant, with the variant's JVM flags after its own, so a
     * later flag wins: "quench-client" with a variant "g1" adds "quench+g1-client". A variant runs
     * from the same game directory as its profile, with the same caches, taking turns with it, so
     * the report's difference between the two is the flags'. "{profile}" in a flag becomes the
     * variant's name, for files that must be its own, such as a CDS archive.
     */
    static void withVariants(Map<String, LaunchSpec> profiles, Map<String, List<String>> variants) {
        if (variants.isEmpty()) {
            return;
        }
        Map<String, LaunchSpec> all = new LinkedHashMap<>();
        for (Map.Entry<String, LaunchSpec> profile : profiles.entrySet()) {
            LaunchSpec spec = profile.getValue();
            all.put(profile.getKey(), spec);
            String suffix = "-" + spec.side();
            String name = profile.getKey();
            String base = name.endsWith(suffix) ? name.substring(0, name.length() - suffix.length()) : name;
            for (Map.Entry<String, List<String>> variant : variants.entrySet()) {
                String variantName = base + "+" + variant.getKey() + (name.endsWith(suffix) ? suffix : "");
                List<String> jvmArgs = new ArrayList<>(spec.jvmArgs());
                variant.getValue().forEach(flag -> jvmArgs.add(flag.replace("{profile}", variantName)));
                all.put(variantName, new LaunchSpec(spec.side(), spec.java(), jvmArgs, spec.classpath(), spec.mainClass(), spec.args(),
                        spec.workingDir()));
            }
        }
        profiles.clear();
        profiles.putAll(all);
    }

    /**
     * A client profile changed for in-game runs. It gets a game directory of its own next to the
     * usual one, so the settings in-game runs need (no frame cap, no VSync) never touch startup
     * runs, and it starts with quick play into the benchmark world, in a 1280×720 window.
     */
    private static LaunchSpec worldSpec(LaunchSpec spec) {
        String directory = spec.workingDir() + "-world";
        List<String> args = new ArrayList<>(spec.args());
        int gameDir = args.indexOf("--gameDir");
        if (gameDir >= 0 && gameDir + 1 < args.size()) {
            args.set(gameDir + 1, directory);
        } else {
            args.addAll(List.of("--gameDir", directory));
        }
        args.addAll(List.of("--quickPlaySingleplayer", WORLD_NAME, "--width", "1280", "--height", "720"));
        return new LaunchSpec(spec.side(), spec.java(), spec.jvmArgs(), spec.classpath(), spec.mainClass(), args, directory);
    }

    /**
     * The world every in-game run starts from, made once and kept in {@code base}: the first
     * profile plays the template, a world with nothing but a level.dat and the benchmark seed,
     * which generates the terrain around the player, and that world is kept. So every profile
     * plays the same terrain from the same spot.
     */
    private void ensureBaseWorld(Path template, Path base) throws IOException, InterruptedException {
        Path setup = base.resolveSibling(base.getFileName() + ".setup.txt");
        if (Files.exists(base.resolve("level.dat")) && Files.exists(setup) && Files.readString(setup).strip().equals(WORLD_SETUP_VERSION)) {
            return;
        }
        // The harness's own copy, made by an older setup: generated again below
        deleteTree(base);
        if (!Files.exists(template.resolve("level.dat"))) {
            throw new IllegalStateException("No world at " + template + " to generate the benchmark world from. Run the vanilla server "
                    + "benchmark once, which creates it (Gradle: -Pbench.profiles=vanilla -Pbench.sides=server), or pass another with --world-template");
        }
        String first = profiles.keySet().iterator().next();
        Path world = savesOf(first).resolve(WORLD_NAME);
        deleteTree(world);
        copyWorld(template, world);
        System.out.printf("Generating the benchmark world with %s, from %s%n", first, template);
        // Long enough to generate everything in view, so measured runs never wait on world generation
        Run run = run(first, 0, first + "-worldgen", Math.max(worldSeconds, WORLD_GENERATION_SECONDS),
                List.of("-Dquench.probe.worldCommands=" + String.join(";", WORLD_SETUP)));
        if (!run.succeeded()) {
            throw new IllegalStateException("Couldn't generate the benchmark world: " + run.failure());
        }
        copyWorld(world, base);
        Files.writeString(setup, WORLD_SETUP_VERSION + "\n");
    }

    private Path savesOf(String profile) {
        return Path.of(profiles.get(profile).workingDir()).resolve("saves");
    }

    /** Copies a world folder, leaving out the lock a running game holds. */
    private static void copyWorld(Path from, Path to) throws IOException {
        try (Stream<Path> paths = Files.walk(from)) {
            for (Path path : paths.toList()) {
                if (path.getFileName().toString().equals("session.lock")) {
                    continue;
                }
                Path target = to.resolve(from.relativize(path).toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(path, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    /**
     * Mirrors the profile's usual mods folder into its in-game directory, so both run the same
     * mods. Jars that are already there unchanged aren't copied again.
     */
    private static void syncMods(Path usualDirectory, Path directory) throws IOException {
        Path source = usualDirectory.resolve("mods");
        Path target = directory.resolve("mods");
        if (!Files.isDirectory(source)) {
            deleteTree(target);
            return;
        }
        Files.createDirectories(target);
        Set<String> names = new HashSet<>();
        try (Stream<Path> files = Files.list(source)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                names.add(file.getFileName().toString());
                Path copy = target.resolve(file.getFileName().toString());
                if (!Files.exists(copy) || Files.size(copy) != Files.size(file)
                        || !Files.getLastModifiedTime(copy).equals(Files.getLastModifiedTime(file))) {
                    Files.copy(file, copy, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
                }
            }
        }
        try (Stream<Path> files = Files.list(target)) {
            for (Path file : files.toList()) {
                if (!names.contains(file.getFileName().toString())) {
                    deleteTree(file);
                }
            }
        }
    }

    /**
     * What every thread of a stuck game is doing, with the locks each holds, from the jcmd next
     * to the profile's java, before the game is killed.
     */
    private static void threadDump(LaunchSpec spec, long pid, Path file) {
        String jcmd = Path.of(spec.java()).resolveSibling(File.separatorChar == '\\' ? "jcmd.exe" : "jcmd").toString();
        try {
            Process dump = new ProcessBuilder(jcmd, String.valueOf(pid), "Thread.print", "-l")
                    .redirectErrorStream(true).redirectOutput(file.toFile()).start();
            if (!dump.waitFor(60, TimeUnit.SECONDS)) {
                dump.destroyForcibly();
            }
        } catch (IOException e) {
            System.out.println("  Couldn't dump the stuck game's threads: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Sets options in options.txt, keeping every other line as the game wrote it. */
    private static void setOptions(Path file, Map<String, String> options) throws IOException {
        List<String> lines = Files.exists(file) ? new ArrayList<>(Files.readAllLines(file)) : new ArrayList<>();
        Map<String, String> missing = new LinkedHashMap<>(options);
        for (int i = 0; i < lines.size(); i++) {
            int colon = lines.get(i).indexOf(':');
            String key = colon < 0 ? lines.get(i) : lines.get(i).substring(0, colon);
            if (missing.containsKey(key)) {
                lines.set(i, key + ":" + missing.remove(key));
            }
        }
        missing.forEach((key, value) -> lines.add(key + ":" + value));
        Files.write(file, lines);
    }

    private static Map<String, String> linkedMap(String... keysAndValues) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put(keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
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
        return run(profile, index, profile + "-" + (index < 0 ? "warmup" + -index : String.valueOf(index)), worldSeconds, List.of());
    }

    /**
     * @param seconds  how long an in-game run plays
     * @param jvmArgs  more JVM flags for this run alone
     */
    private Run run(String profile, int index, String label, int seconds, List<String> jvmArgs) throws IOException, InterruptedException {
        LaunchSpec spec = profiles.get(profile);
        Path result = runsDirectory.resolve(label + ".json");
        Path log = runsDirectory.resolve(label + ".log");
        Files.deleteIfExists(result);
        int sequence = ++launched;
        String startedAt = Instant.now().toString();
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
        if (worldSeconds > 0) {
            command.add("-Dquench.probe.world=" + seconds);
        }
        command.addAll(jvmArgs);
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
            Path threads = runsDirectory.resolve(label + ".threads.txt");
            threadDump(spec, process.pid(), threads);
            process.destroyForcibly().waitFor();
            failure = "timed out after " + timeout.toSeconds() + " s; see " + log + " and the threads in " + threads;
        } else if (!Files.exists(result)) {
            failure = "exited with code " + process.exitValue() + " before reaching its marker; see " + log;
        } else {
            values = JsonParser.parseString(Files.readString(result)).getAsJsonObject();
            String screen = values.get("screen").isJsonNull() ? null : values.get("screen").getAsString();
            if (worldSeconds > 0) {
                // In the world, any open screen (paused, dead, an error) means the run didn't play
                if (!"none".equals(screen)) {
                    failure = "ended on " + screen + " instead of in the world";
                }
            } else if (spec.isClient() && !TITLE_SCREEN.equals(screen)) {
                failure = "finished loading on " + screen + " instead of the title screen";
            }
        }

        Run run = new Run(profile, spec.side(), index, sequence, startedAt, failure == null ? values : null, failure);
        if (failure != null) {
            System.out.printf("  %-16s %s%n", label, "FAILED: " + failure);
        } else if (worldSeconds > 0) {
            System.out.printf("  %-16s in the world after %5.2f s, %6.1f FPS (slowest 1%%: %5.1f), %5.2f ms per tick, %6.1f MB live heap%n",
                    label, run.value("worldJoinMs") / 1000, run.value("fps"), run.value("onePercentLowFps"), run.value("msptAvg"),
                    run.value("liveHeapBytes") / (1024 * 1024));
        } else {
            System.out.printf("  %-16s %6.2f s to %s, %6.1f MB live heap%n", label, run.value("startToMarkMs") / 1000,
                    spec.isClient() ? "title screen" : "Done", run.value("liveHeapBytes") / (1024 * 1024));
        }
        return run;
    }
}
