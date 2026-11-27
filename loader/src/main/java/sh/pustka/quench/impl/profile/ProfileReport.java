package sh.pustka.quench.impl.profile;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import sh.pustka.quench.impl.share.Interners;

/** The tick profiler's report, from what a session measured. */
final class ProfileReport {
    private ProfileReport() {
    }

    /** One listener: whose, which method, and whether it listens to a client event. */
    record ListenerKey(String mod, String listener, boolean client) {
    }

    /** One mod's blocks and items, in the server's worlds or the client's. */
    record BehaviorKey(String mod, boolean client) {
    }

    /**
     * What a session measured.
     *
     * @param ticks          the server ticks that ran while the session did
     * @param tickMillis     their average time
     * @param frames         about how many frames the client drew, or 0 on a dedicated server
     * @param listenerNanos  time in each listener
     * @param behaviorNanos  time in each mod's block and item behaviors, on each side
     * @param workerNanos    time each mod's jobs took on worker threads during the session
     * @param samples        sampled stacks by thread, then by owner; empty if sampling was off
     * @param modNames       each mod id's name
     */
    record Data(double seconds, int ticks, double tickMillis, int frames, Map<ListenerKey, Long> listenerNanos,
                Map<BehaviorKey, Long> behaviorNanos, Map<String, Long> workerNanos, Map<String, Map<String, Long>> samples,
                Map<String, String> modNames, List<Interners.Report> interners) {
    }

    static List<String> lines(Data data) {
        List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT, "Quench profile: %.1f s, %d server ticks taking %.2f ms each on average",
                data.seconds(), data.ticks(), data.tickMillis()));
        if (data.samples().isEmpty()) {
            lines.add("Java Flight Recorder wasn't available, so only what Quench calls was timed");
        }
        section(data, false, "Server thread, per tick, the most first", Math.max(1, data.ticks()), "tick", lines);
        if (data.frames() > 0) {
            section(data, true, String.format(Locale.ROOT, "Render thread, per frame over about %d frames", data.frames()), data.frames(),
                    "frame", lines);
        }
        if (!data.workerNanos().isEmpty()) {
            List<String> parts = new ArrayList<>();
            data.workerNanos().entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                    .forEach(entry -> parts.add(String.format(Locale.ROOT, "%s %.1f ms", name(data, entry.getKey()), entry.getValue() / 1e6)));
            lines.add("Worker threads, in all: " + String.join(", ", parts));
        }
        Map<String, int[]> shared = new HashMap<>();
        for (Interners.Report interner : data.interners()) {
            if (!interner.mod().equals("quench") && interner.size() > 0) {
                int[] totals = shared.computeIfAbsent(interner.mod(), m -> new int[3]);
                totals[0]++;
                totals[1] += interner.size();
                totals[2] += (int) Math.min(Integer.MAX_VALUE, interner.duplicates());
            }
        }
        shared.forEach((mod, totals) -> lines.add(String.format(Locale.ROOT, "Shared data: %s keeps %d values in %d %s, and saved %d copies",
                name(data, mod), totals[1], totals[0], totals[0] == 1 ? "interner" : "interners", totals[2])));
        return lines;
    }

    /**
     * The server thread's section, or the render thread's: each mod's time in its listeners and its
     * blocks and items, per tick or frame, and its share of the thread's samples. Mods with nothing
     * measured, such as ones whose listeners didn't run, are only counted.
     */
    private static void section(Data data, boolean client, String title, int per, String unit, List<String> lines) {
        Map<String, Long> samples = data.samples().getOrDefault(Sampler.THREADS.get(client ? 1 : 0), Map.of());
        long sampleTotal = samples.values().stream().mapToLong(Long::longValue).sum();
        Set<String> mods = new LinkedHashSet<>();
        data.listenerNanos().keySet().stream().filter(key -> key.client() == client).forEach(key -> mods.add(key.mod()));
        data.behaviorNanos().keySet().stream().filter(key -> key.client() == client).forEach(key -> mods.add(key.mod()));
        mods.addAll(samples.keySet());
        // A sample stands for the time between samples. It also covers a mod's listeners, so the
        // larger of the two is the better guess at what the mod takes
        long period = Sampler.PERIOD.toNanos();
        List<String> ordered = new ArrayList<>(mods);
        ordered.sort(Comparator.comparingLong((String mod) -> -Math.max(timed(data, mod, client), samples.getOrDefault(mod, 0L) * period))
                .thenComparing(mod -> mod));
        lines.add(data.samples().isEmpty() ? title + ":" : String.format(Locale.ROOT, "%s, from %d samples:", title, sampleTotal));
        int unmeasured = 0;
        for (String mod : ordered) {
            long sampled = samples.getOrDefault(mod, 0L);
            if (timed(data, mod, client) == 0 && sampled == 0) {
                unmeasured++;
                continue;
            }
            List<String> parts = new ArrayList<>();
            if (data.listenerNanos().keySet().stream().anyMatch(key -> key.mod().equals(mod) && key.client() == client)) {
                parts.add(String.format(Locale.ROOT, "%.3f ms in listeners", listenerNanos(data, mod, client) / 1e6 / per));
            }
            Long behaviors = data.behaviorNanos().get(new BehaviorKey(mod, client));
            if (behaviors != null) {
                parts.add(String.format(Locale.ROOT, "%.3f ms in blocks and items", behaviors / 1e6 / per));
            }
            String line = "  " + name(data, mod) + ": " + String.join(", ", parts);
            if (sampleTotal > 0) {
                line += String.format(Locale.ROOT, "%s%.1f%% of samples", parts.isEmpty() ? "" : "; ", 100.0 * sampled / sampleTotal);
            }
            lines.add(line);
            slowest(data, mod, client, per, unit).ifPresent(lines::add);
        }
        if (unmeasured > 0) {
            lines.add(String.format(Locale.ROOT, "  and %d more %s, with nothing measured", unmeasured, unmeasured == 1 ? "mod" : "mods"));
        }
    }

    private static Optional<String> slowest(Data data, String mod, boolean client, int per, String unit) {
        return data.listenerNanos().entrySet().stream()
                .filter(entry -> entry.getKey().mod().equals(mod) && entry.getKey().client() == client && entry.getValue() > 0)
                .max(Map.Entry.comparingByValue())
                .map(entry -> String.format(Locale.ROOT, "    its slowest listener: %s, %.3f ms per %s", entry.getKey().listener(),
                        entry.getValue() / 1e6 / per, unit));
    }

    private static long listenerNanos(Data data, String mod, boolean client) {
        return data.listenerNanos().entrySet().stream()
                .filter(entry -> entry.getKey().mod().equals(mod) && entry.getKey().client() == client)
                .mapToLong(Map.Entry::getValue).sum();
    }

    /** A mod's time in its listeners and its blocks and items, on one side. */
    private static long timed(Data data, String mod, boolean client) {
        return listenerNanos(data, mod, client) + data.behaviorNanos().getOrDefault(new BehaviorKey(mod, client), 0L);
    }

    private static String name(Data data, String mod) {
        if (mod.equals(Sampler.MINECRAFT)) {
            return "Minecraft and Java";
        }
        if (mod.equals("quench")) {
            return "Quench";
        }
        String name = data.modNames().get(mod);
        return name == null ? mod : name + " (" + mod + ")";
    }
}
