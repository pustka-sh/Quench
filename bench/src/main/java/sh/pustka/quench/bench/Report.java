package sh.pustka.quench.bench;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.DoubleFunction;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/** Writes report.md for people and results.json with every run for further analysis. */
final class Report {
    private static final double MB = 1024 * 1024;
    /** The spec's headline target: title screen in under 20 seconds. */
    private static final double TITLE_SCREEN_TARGET_MS = 20_000;
    /** Profile and baseline pairs to compare, when both ran. Quench against Fabric is Milestone 2's gate. */
    private static final List<String[]> COMPARISONS = List.of(
            new String[] {"quench", "vanilla"},
            new String[] {"fabric", "vanilla"},
            new String[] {"quench", "fabric"});

    private record Metric(String key, String label, DoubleFunction<String> format) {
    }

    /** A stretch of startup that ends at the named phase; {@link #END} is the final marker. */
    private record Phase(String endsAt, String label) {
    }

    private static final String END = "end";
    private static final List<Phase> CLIENT_PHASES = List.of(
            new Phase("main", "Start → main"),
            new Phase("reloadStart", "main → reload start"),
            new Phase("reloadDone", "Resource reload"),
            new Phase(END, "Fade-out to title"));
    private static final List<Phase> SERVER_PHASES = List.of(
            new Phase("main", "Start → main"),
            new Phase("initServer", "main → initServer"),
            new Phase(END, "initServer → Done"));

    private static final List<Metric> METRICS = List.of(
            new Metric("startToMarkMs", "Start to marker", ms -> String.format(Locale.ROOT, "%.2f s", ms / 1000)),
            new Metric("cpuTimeMs", "CPU time", ms -> String.format(Locale.ROOT, "%.1f s", ms / 1000)),
            new Metric("liveHeapBytes", "Live heap", bytes -> String.format(Locale.ROOT, "%.1f MB", bytes / MB)),
            new Metric("nonHeapUsedBytes", "Non-heap", bytes -> String.format(Locale.ROOT, "%.0f MB", bytes / MB)),
            new Metric("loadedClasses", "Classes loaded", count -> String.format(Locale.ROOT, "%,.0f", count)));

    private Report() {
    }

    static void write(Path out, String minecraft, int warmup, int runs, boolean onlineServices, boolean cold,
                      Map<String, LaunchSpec> profiles, List<Run> results) throws IOException {
        String javaVersion = results.stream().filter(Run::succeeded).findFirst()
                .map(run -> run.values().get("javaVersion").getAsString()).orElse("unknown");
        StringBuilder md = new StringBuilder();
        md.append("# Quench startup benchmark\n\n");
        md.append(String.format(Locale.ROOT, "Minecraft %s · %s start · %d measured runs per profile after %d warm-up · %s%n%n",
                minecraft, cold ? "cold" : "warm", runs, warmup, LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))));
        md.append("Machine: ").append(Machine.describe()).append(" · Java ").append(javaVersion).append("\n\n");
        md.append("Start to marker is process start to the title screen (client: the loading overlay is gone) "
                + "or to the \"Done\" line (server). Live heap is what a full GC leaves at the marker, from a class histogram. "
                + "Figures are medians unless noted.\n\n");
        md.append(cold
                ? "Cold start: every loader's caches (.quench, .fabric) were deleted before each run. The OS file cache stays warm.\n\n"
                : "Warm start: each loader keeps its caches from earlier runs.\n\n");
        md.append(onlineServices
                ? "Mojang's online services were reachable, so network latency is part of these times.\n\n"
                : "Mojang's online services were made unreachable, so network lookups fail at once instead of adding seconds at random. "
                        + "A real player with a real account also waits on the network.\n\n");

        md.append("## Start to marker\n\n");
        md.append("| Profile | Median | Min | Max | Runs |\n| --- | --- | --- | --- | --- |\n");
        for (String profile : profiles.keySet()) {
            List<Double> values = values(results, profile, "startToMarkMs");
            long failed = results.stream().filter(r -> r.profile().equals(profile) && !r.succeeded()).count();
            Metric time = METRICS.getFirst();
            md.append("| ").append(profile).append(" | ")
                    .append(format(time, median(values))).append(" | ")
                    .append(format(time, values.isEmpty() ? Double.NaN : Collections.min(values))).append(" | ")
                    .append(format(time, values.isEmpty() ? Double.NaN : Collections.max(values))).append(" | ")
                    .append(values.size()).append(failed > 0 ? " (" + failed + " failed)" : "").append(" |\n");
        }

        phases(md, profiles, results, "client", CLIENT_PHASES);
        phases(md, profiles, results, "server", SERVER_PHASES);

        for (String[] comparison : COMPARISONS) {
            compare(md, profiles, results, comparison[0], comparison[1]);
        }

        md.append("\n## Headline target\n\n");
        for (String profile : profiles.keySet()) {
            if (!profiles.get(profile).isClient()) {
                continue;
            }
            double median = median(values(results, profile, "startToMarkMs"));
            md.append(String.format(Locale.ROOT, "- %s: %.2f s to the title screen, %s the 20 s target%n",
                    profile, median / 1000, median < TITLE_SCREEN_TARGET_MS ? "under" : "OVER"));
        }

        List<Run> failures = results.stream().filter(r -> !r.succeeded()).toList();
        if (!failures.isEmpty()) {
            md.append("\n## Failed runs\n\n");
            failures.forEach(r -> md.append("- ").append(r.profile()).append(" #").append(r.index()).append(": ").append(r.failure()).append('\n'));
        }

        Files.writeString(out.resolve("report.md"), md.toString(), StandardCharsets.UTF_8);
        Files.writeString(out.resolve("results.json"), json(minecraft, javaVersion, results), StandardCharsets.UTF_8);
        System.out.println();
        System.out.print(md);
    }

    /**
     * Writes one "profile compared with baseline" table, for each side both profiles ran.
     * The difference is the profile's median relative to the baseline's: negative is better.
     */
    private static void compare(StringBuilder md, Map<String, LaunchSpec> profiles, List<Run> results, String profile, String baseline) {
        List<String> sides = new ArrayList<>();
        for (String side : List.of("client", "server")) {
            if (profiles.containsKey(profile + "-" + side) && profiles.containsKey(baseline + "-" + side)) {
                sides.add(side);
            }
        }
        if (sides.isEmpty()) {
            return;
        }
        md.append("\n## ").append(title(profile)).append(" compared with ").append(title(baseline)).append("\n\n");
        md.append("| Side | Metric | ").append(title(baseline)).append(" | ").append(title(profile))
                .append(" | Difference |\n| --- | --- | --- | --- | --- |\n");
        for (String side : sides) {
            for (Metric metric : METRICS) {
                double base = median(values(results, baseline + "-" + side, metric.key()));
                double value = median(values(results, profile + "-" + side, metric.key()));
                md.append("| ").append(side).append(" | ").append(metric.label()).append(" | ")
                        .append(format(metric, base)).append(" | ").append(format(metric, value)).append(" | ")
                        .append(String.format(Locale.ROOT, "%+.1f%%", (value - base) / base * 100)).append(" |\n");
            }
        }
    }

    /**
     * One row per profile: each stretch of startup as "median (min–max)". A stretch whose range is
     * wide is where run-to-run variance comes from.
     */
    private static void phases(StringBuilder md, Map<String, LaunchSpec> profiles, List<Run> results, String side, List<Phase> phases) {
        List<String> names = profiles.keySet().stream().filter(p -> p.endsWith("-" + side)).toList();
        if (names.isEmpty()) {
            return;
        }
        md.append("\n## Startup phases (").append(side).append(")\n\n| Profile |");
        phases.forEach(phase -> md.append(' ').append(phase.label()).append(" |"));
        md.append("\n| --- |").append(" --- |".repeat(phases.size())).append('\n');
        for (String profile : names) {
            md.append("| ").append(profile).append(" |");
            for (int i = 0; i < phases.size(); i++) {
                List<Double> durations = new ArrayList<>();
                for (Run run : results) {
                    if (!run.profile().equals(profile) || !run.succeeded()) {
                        continue;
                    }
                    double end = at(run, phases.get(i).endsAt());
                    double start = i == 0 ? 0 : at(run, phases.get(i - 1).endsAt());
                    if (!Double.isNaN(start) && !Double.isNaN(end)) {
                        durations.add(end - start);
                    }
                }
                md.append(durations.isEmpty() ? " n/a |" : String.format(Locale.ROOT, " %.2f s (%.2f–%.2f) |",
                        median(durations) / 1000, Collections.min(durations) / 1000, Collections.max(durations) / 1000));
            }
            md.append('\n');
        }
    }

    /** Milliseconds from process start to a phase in one run, or NaN if the probe didn't record it. */
    private static double at(Run run, String phase) {
        if (phase.equals(END)) {
            return run.value("startToMarkMs");
        }
        JsonObject recorded = run.values().getAsJsonObject("phases");
        return recorded != null && recorded.has(phase) ? recorded.get(phase).getAsDouble() : Double.NaN;
    }

    private static String title(String profile) {
        return Character.toUpperCase(profile.charAt(0)) + profile.substring(1);
    }

    private static List<Double> values(List<Run> results, String profile, String metric) {
        List<Double> values = new ArrayList<>();
        for (Run run : results) {
            if (run.profile().equals(profile) && run.succeeded()) {
                values.add(run.value(metric));
            }
        }
        return values;
    }

    private static double median(List<Double> values) {
        if (values.isEmpty()) {
            return Double.NaN;
        }
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int middle = sorted.size() / 2;
        return sorted.size() % 2 == 1 ? sorted.get(middle) : (sorted.get(middle - 1) + sorted.get(middle)) / 2;
    }

    private static String format(Metric metric, double value) {
        return Double.isNaN(value) ? "n/a" : metric.format().apply(value);
    }

    private static String json(String minecraft, String javaVersion, List<Run> results) {
        JsonObject root = new JsonObject();
        root.addProperty("minecraft", minecraft);
        root.addProperty("java", javaVersion);
        root.addProperty("machine", Machine.describe());
        JsonArray runs = new JsonArray();
        for (Run run : results) {
            JsonObject entry = new JsonObject();
            entry.addProperty("profile", run.profile());
            entry.addProperty("side", run.side());
            entry.addProperty("run", run.index());
            if (run.succeeded()) {
                entry.add("values", run.values());
            } else {
                entry.addProperty("failure", run.failure());
            }
            runs.add(entry);
        }
        root.add("runs", runs);
        return new GsonBuilder().setPrettyPrinting().create().toJson(root);
    }

    /** Enough about the machine to compare reports from different runs. */
    private static final class Machine {
        static String describe() {
            String memory = ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os
                    ? String.format(Locale.ROOT, "%.0f GB RAM", os.getTotalMemorySize() / (MB * 1024)) : "unknown RAM";
            return String.format(Locale.ROOT, "%s, %d threads, %s, %s %s", cpuName(),
                    Runtime.getRuntime().availableProcessors(), memory, System.getProperty("os.name"), System.getProperty("os.version"));
        }

        private static String cpuName() {
            String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
            try {
                if (os.startsWith("windows")) {
                    String output = command("reg", "query", "HKLM\\HARDWARE\\DESCRIPTION\\System\\CentralProcessor\\0", "/v", "ProcessorNameString");
                    int index = output.indexOf("REG_SZ");
                    if (index >= 0) {
                        return output.substring(index + "REG_SZ".length()).strip();
                    }
                } else if (os.startsWith("mac")) {
                    return command("sysctl", "-n", "machdep.cpu.brand_string").strip();
                } else {
                    for (String line : Files.readAllLines(Path.of("/proc/cpuinfo"))) {
                        if (line.startsWith("model name")) {
                            return line.substring(line.indexOf(':') + 1).strip();
                        }
                    }
                }
            } catch (IOException | InterruptedException e) {
                // Fall through to the generic name
            }
            return "unknown CPU";
        }

        private static String command(String... command) throws IOException, InterruptedException {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            process.waitFor();
            return output;
        }
    }
}
