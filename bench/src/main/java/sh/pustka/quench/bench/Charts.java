package sh.pustka.quench.bench;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

/**
 * Draws a benchmark session's charts as SVG next to its report: every run of every profile, the
 * startup phases, and the runs in the order they launched. The harness draws them as it finishes;
 * {@code Charts <results.json> <folder>} draws them again for any earlier session's results.
 *
 * <p>The charts are plain SVG text. Their colors come from one palette with steps for light and
 * dark backgrounds, whose neighboring colors stay distinct for color-blind readers too, and they
 * follow the viewer's light or dark setting. Opened on its own, a chart shows each mark's numbers
 * in a tooltip. Published results get their charts in pustka-sh/quench-benchmarks instead, from
 * its own scripts.
 */
final class Charts {
    private static final double MB = 1024 * 1024;
    /** The width of every chart's drawing, inside its margin. */
    private static final double WIDTH = 720;
    private static final double MARGIN = 16;
    private static final double ROW = 22;
    private static final double BAR = 16;
    private static final double BAR_PITCH = 28;
    /** Vertical offsets for one row's dots, so runs with the same value don't hide each other. */
    private static final double[] JITTER = {0, -4, 4, -2, 2, -6, 6};
    private static final String[] LIGHT_SERIES = {"#2a78d6", "#eb6834", "#1baf7a", "#eda100", "#e87ba4", "#008300", "#6250d6", "#e34948"};
    private static final String[] DARK_SERIES = {"#3987e5", "#d95926", "#199e70", "#c98500", "#d55181", "#0ca30c", "#9085e9", "#e66767"};
    /** Phases take the series colors from aqua on, apart from the blue that marks runs. */
    private static final int FIRST_PHASE_SLOT = 3;
    private static final List<String> CHARTS = List.of("runs.svg", "phases.svg", "order.svg");
    private static final Pattern FULL_HASH = Pattern.compile("\\b([0-9a-f]{7})[0-9a-f]{33}\\b");

    /** A chart that was drawn: its file, and what it shows. */
    record Chart(Path file, String title) {
    }

    /** A number each run records, and how a chart shows it. */
    record Measure(String key, String label, double scale, String unit, int decimals) {
        double of(Result run) {
            return run.value(key) / scale;
        }

        String format(double value) {
            return withUnit(String.format(Locale.ROOT, "%,." + decimals + "f", value));
        }

        /** A tick label: as many decimal places as the ticks need, without trailing zeros. */
        String tick(double value, int places) {
            String number = String.format(Locale.ROOT, "%,." + places + "f", value);
            if (number.contains(".")) {
                number = number.replaceAll("\\.?0+$", "");
            }
            return withUnit(number);
        }

        private String withUnit(String number) {
            return unit.isEmpty() ? number : number + " " + unit;
        }
    }

    static final Measure START = new Measure("startToMarkMs", "Start to marker", 1000, "s", 2);
    static final Measure MSPT = new Measure("msptAvg", "Milliseconds per tick", 1, "ms", 2);
    private static final Measure SECONDS = new Measure("", "", 1, "s", 2);
    /** What startup runs record, in the order the report shows it. */
    private static final List<Measure> STARTUP = List.of(
            START,
            new Measure("cpuTimeMs", "CPU time", 1000, "s", 1),
            new Measure("liveHeapBytes", "Live heap", MB, "MB", 1),
            new Measure("nonHeapUsedBytes", "Non-heap", MB, "MB", 0),
            new Measure("loadedClasses", "Classes loaded", 1, "", 0));
    /** What in-game runs record, in the order the report shows it. */
    private static final List<Measure> WORLD = List.of(
            new Measure("worldJoinMs", "Start → in the world", 1000, "s", 2),
            new Measure("worldLoadMs", "World load", 1000, "s", 2),
            new Measure("fps", "Average FPS", 1, "", 0),
            new Measure("onePercentLowFps", "Slowest 1% FPS", 1, "", 0),
            new Measure("frameMsP99", "Frame time, 99th percentile", 1, "ms", 2),
            MSPT,
            new Measure("msptP95", "Milliseconds per tick, 95th percentile", 1, "ms", 2),
            new Measure("cpuInWorldMs", "CPU time while playing", 1000, "s", 1),
            new Measure("liveHeapBytes", "Live heap after playing", MB, "MB", 1));

    private Charts() {
    }

    /** {@code <results.json> <folder>}: draws an earlier session's charts again. */
    public static void main(String[] args) throws IOException {
        if (args.length != 2) {
            System.err.println("Usage: Charts <results.json> <folder>");
            System.exit(2);
        }
        session(Path.of(args[0]), Path.of(args[1])).forEach(chart -> System.out.println("Chart: " + chart.file()));
    }

    /** One session's results.json. */
    record Results(String minecraft, String java, String machine, String revision, String startedAt, List<String> profiles,
                   List<Result> runs) {
        static Results read(Path file) throws IOException {
            JsonObject root = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            JsonObject session = root.get("session") instanceof JsonObject object ? object : new JsonObject();
            List<Result> runs = new ArrayList<>();
            for (JsonElement element : root.getAsJsonArray("runs")) {
                JsonObject run = element.getAsJsonObject();
                runs.add(new Result(run.get("profile").getAsString(), string(run, "side"), run.get("run").getAsInt(),
                        // Older files have no sequence, but list the runs in the order they ran
                        run.has("sequence") ? run.get("sequence").getAsInt() : runs.size() + 1,
                        run.get("values") instanceof JsonObject values ? values : null));
            }
            // The order the harness was given the profiles in, which older files don't record
            Set<String> order = new LinkedHashSet<>();
            if (session.get("profiles") instanceof JsonObject launched) {
                order.addAll(launched.keySet());
            }
            Set<String> ran = new LinkedHashSet<>();
            runs.stream().map(Result::profile).sorted(Charts::natural).forEach(ran::add);
            order.retainAll(ran);
            order.addAll(ran);
            return new Results(string(root, "minecraft"), string(root, "java"), string(root, "machine"), string(session, "revision"),
                    string(session, "startedAt"), List.copyOf(order), List.copyOf(runs));
        }

        List<Result> succeeded(String profile) {
            return runs.stream().filter(run -> run.profile().equals(profile) && run.succeeded()).toList();
        }

        long failed(String profile) {
            return runs.stream().filter(run -> run.profile().equals(profile) && !run.succeeded()).count();
        }

        String side(String profile) {
            return runs.stream().filter(run -> run.profile().equals(profile)).map(Result::side).filter(Objects::nonNull).findFirst()
                    .orElse(profile.endsWith("-server") ? "server" : "client");
        }
    }

    /** One run: what the probe recorded, or no values if the run failed. */
    record Result(String profile, String side, int run, int sequence, JsonObject values) {
        boolean succeeded() {
            return values != null;
        }

        /** A number the run recorded, or NaN if it didn't record it. */
        double value(String key) {
            JsonElement value = values == null ? null : values.get(key);
            return value instanceof JsonPrimitive number && number.isNumber() ? number.getAsDouble() : Double.NaN;
        }

        /** Milliseconds from process start to a phase of startup, or NaN if the probe didn't record it. */
        double at(String phase) {
            if (phase.equals(Report.END)) {
                return value("startToMarkMs");
            }
            if (values != null && values.get("phases") instanceof JsonObject phases && phases.get(phase) instanceof JsonPrimitive time
                    && time.isNumber()) {
                return time.getAsDouble();
            }
            return Double.NaN;
        }
    }

    /**
     * Draws a session's charts into a folder from its results.json: every run of every profile,
     * the startup phases, and the runs in the order they launched.
     */
    static List<Chart> session(Path resultsFile, Path folder) throws IOException {
        Results results = Results.read(resultsFile);
        boolean world = results.runs().stream().anyMatch(run -> !Double.isNaN(run.value("worldJoinMs")));
        List<String> about = about(results);
        Files.createDirectories(folder);
        // Charts an earlier session drew here that this one doesn't
        for (String name : CHARTS) {
            Files.deleteIfExists(folder.resolve(name));
        }

        List<Chart> charts = new ArrayList<>();
        Svg runs = dotPlot(results, world ? WORLD : STARTUP, "Every run, by profile", about);
        if (runs != null) {
            charts.add(write(runs, folder.resolve("runs.svg")));
        }
        if (!world) {
            Svg phases = phases(results, "Startup phases, medians", about);
            if (phases != null) {
                charts.add(write(phases, folder.resolve("phases.svg")));
            }
        }
        Measure ordered = world ? MSPT : START;
        Svg order = order(results, ordered, ordered.label() + " in launch order", about);
        if (order != null) {
            charts.add(write(order, folder.resolve("order.svg")));
        }
        return charts;
    }

    /** One panel per measure and one row per profile: each run a dot, and the median a tick, with its value at the end. */
    private static Svg dotPlot(Results results, List<Measure> measures, String title, List<String> about) {
        List<String> profiles = results.profiles();
        List<String> labels = profiles.stream()
                .map(profile -> results.failed(profile) > 0 ? profile + " · " + results.failed(profile) + " failed" : profile).toList();
        double left = Math.clamp(widest(labels) + 20, 110, 360);
        double right = WIDTH - 90;
        Svg svg = new Svg(title, about);
        List<String> drawn = new ArrayList<>();
        double y = svg.top();
        for (Measure measure : measures) {
            List<Double> all = profiles.stream().flatMap(profile -> results.succeeded(profile).stream()).map(measure::of)
                    .filter(value -> !Double.isNaN(value)).toList();
            if (all.isEmpty()) {
                continue;
            }
            drawn.add(measure.label());
            svg.text(0, y + 12, measure.label(), "h t1", null);
            double top = y + 24;
            double bottom = top + profiles.size() * ROW;
            Scale x = Scale.around(Collections.min(all), Collections.max(all), left, right, false);
            for (double tick : x.ticks()) {
                svg.line(x.at(tick), top, x.at(tick), bottom, "grid");
                svg.text(x.at(tick), bottom + 15, measure.tick(tick, x.places()), "t3", "middle");
            }
            for (int i = 0; i < profiles.size(); i++) {
                String profile = profiles.get(i);
                double middle = top + i * ROW + ROW / 2;
                svg.text(left - 12, middle + 4, labels.get(i), "t2", "end");
                List<Result> runs = results.succeeded(profile);
                List<Double> values = new ArrayList<>();
                for (int j = 0; j < runs.size(); j++) {
                    double value = measure.of(runs.get(j));
                    if (!Double.isNaN(value)) {
                        values.add(value);
                        svg.circle(x.at(value), middle + JITTER[j % JITTER.length], 4, "s1 dot",
                                profile + ", run " + runs.get(j).run() + ": " + measure.format(value));
                    }
                }
                if (values.isEmpty()) {
                    svg.text(left + 4, middle + 4, runs.isEmpty() ? "no successful runs" : "not recorded", "t3", null);
                    continue;
                }
                double median = median(values);
                svg.line(x.at(median), middle - 9, x.at(median), middle + 9, "median");
                svg.text(right + 12, middle + 4, measure.format(median), "t1", null);
            }
            y = bottom + 40;
        }
        if (drawn.isEmpty()) {
            return null;
        }
        svg.height(y - 16);
        svg.description("Each profile's runs as dots, with a tick at the median, for " + String.join(", ", drawn) + ".");
        return svg;
    }

    /** The startup phases of a session's profiles: client and server, each in a panel of its own. */
    private static Svg phases(Results results, String title, List<String> about) {
        Map<String, List<String>> sides = new LinkedHashMap<>();
        for (String profile : results.profiles()) {
            List<Result> runs = results.succeeded(profile);
            List<Report.Phase> phases = phasesOf(results.side(profile));
            boolean recorded = !runs.isEmpty() && Arrays.stream(stretches(runs, phases)).noneMatch(Double::isNaN);
            if (recorded) {
                sides.computeIfAbsent(results.side(profile), side -> new ArrayList<>()).add(profile);
            }
        }
        if (sides.isEmpty()) {
            return null;
        }
        Svg svg = new Svg(title, about);
        double y = svg.top();
        for (Map.Entry<String, List<String>> side : sides.entrySet()) {
            if (sides.size() > 1) {
                svg.text(0, y + 12, side.getKey().equals("server") ? "Server" : "Client", "h t1", null);
                y += 26;
            }
            List<String> profiles = side.getValue();
            y = phaseBars(svg, y, profiles, profiles.stream().map(results::succeeded).toList(), phasesOf(side.getKey())) + 10;
        }
        svg.height(y - 16);
        svg.description("Each profile's startup split into the stretches between the probe's markers, medians of its runs.");
        return svg;
    }

    private static List<Report.Phase> phasesOf(String side) {
        return "server".equals(side) ? Report.SERVER_PHASES : Report.CLIENT_PHASES;
    }

    /** Each profile's runs in the order the session launched them, to show anything that drifted over the session. */
    private static Svg order(Results results, Measure measure, String title, List<String> about) {
        List<String> profiles = results.profiles().stream()
                .filter(profile -> results.succeeded(profile).stream().anyMatch(run -> !Double.isNaN(measure.of(run)))).toList();
        // Past eight profiles the colors would have to repeat
        if (profiles.isEmpty() || profiles.size() > LIGHT_SERIES.length) {
            return null;
        }
        Svg svg = new Svg(title, about);
        List<String> swatches = IntStream.range(0, profiles.size()).mapToObj(i -> "s" + (i + 1)).toList();
        double y = legend(svg, svg.top(), profiles, swatches);
        List<String> sides = profiles.stream().map(results::side).distinct().toList();
        int[] launches = profiles.stream().flatMap(profile -> results.succeeded(profile).stream()).mapToInt(Result::sequence).toArray();
        double left = 64;
        double right = WIDTH - 12;
        Scale x = Scale.around(Arrays.stream(launches).min().orElse(0), Arrays.stream(launches).max().orElse(1), left, right, true);
        for (String side : sides) {
            if (sides.size() > 1) {
                svg.text(0, y + 12, side.equals("server") ? "Server" : "Client", "h t1", null);
                y += 26;
            }
            double top = y + 4;
            double bottom = top + 170;
            List<Double> values = profiles.stream().filter(profile -> results.side(profile).equals(side))
                    .flatMap(profile -> results.succeeded(profile).stream()).map(measure::of).filter(value -> !Double.isNaN(value)).toList();
            Scale ys = Scale.around(Collections.min(values), Collections.max(values), bottom, top, false);
            for (double tick : ys.ticks()) {
                svg.line(left, ys.at(tick), right, ys.at(tick), "grid");
                svg.text(left - 10, ys.at(tick) + 4, measure.tick(tick, ys.places()), "t3", "end");
            }
            for (double tick : x.ticks()) {
                svg.text(x.at(tick), bottom + 18, String.format(Locale.ROOT, "%,.0f", tick), "t3", "middle");
            }
            svg.text(right, bottom + 36, "Launch, counting warm-ups", "t3", "end");
            for (int i = 0; i < profiles.size(); i++) {
                String profile = profiles.get(i);
                if (!results.side(profile).equals(side)) {
                    continue;
                }
                List<Result> runs = results.succeeded(profile).stream().filter(run -> !Double.isNaN(measure.of(run)))
                        .sorted(Comparator.comparingInt(Result::sequence)).toList();
                svg.polyline(runs.stream().map(run -> new double[] {x.at(run.sequence()), ys.at(measure.of(run))}).toList(), "l" + (i + 1));
                for (Result run : runs) {
                    svg.circle(x.at(run.sequence()), ys.at(measure.of(run)), 4, "s" + (i + 1) + " ring",
                            profile + ", run " + run.run() + " (launch " + run.sequence() + "): " + measure.format(measure.of(run)));
                }
            }
            y = bottom + 56;
        }
        svg.height(y - 16);
        svg.description("Each run's " + measure.label().toLowerCase(Locale.ROOT) + " in the order the session launched it, a line per profile.");
        return svg;
    }

    /**
     * Draws one stacked bar per profile, each phase of startup the median of its runs, with the
     * median time to the marker at the end. Returns the y below its axis.
     */
    private static double phaseBars(Svg svg, double y, List<String> labels, List<List<Result>> rows, List<Report.Phase> phases) {
        List<String> swatches = IntStream.range(0, phases.size()).mapToObj(j -> "s" + (FIRST_PHASE_SLOT + j)).toList();
        y = legend(svg, y, phases.stream().map(Report.Phase::label).toList(), swatches);
        double[][] stretches = new double[rows.size()][];
        double[] totals = new double[rows.size()];
        double longest = 0;
        for (int i = 0; i < rows.size(); i++) {
            stretches[i] = stretches(rows.get(i), phases);
            totals[i] = median(rows.get(i).stream().map(run -> run.value(START.key()) / 1000).filter(value -> !Double.isNaN(value)).toList());
            double sum = Arrays.stream(stretches[i]).filter(value -> !Double.isNaN(value)).sum();
            longest = Math.max(longest, Double.isNaN(totals[i]) ? sum : Math.max(sum, totals[i]));
        }
        double left = Math.clamp(widest(labels) + 20, 100, 320);
        double right = WIDTH - 70;
        Scale xs = Scale.fromZero(longest, left, right);
        double top = y + 4;
        double bottom = top + rows.size() * BAR_PITCH - (BAR_PITCH - BAR) + 6;
        for (double tick : xs.ticks()) {
            svg.line(xs.at(tick), top - 4, xs.at(tick), bottom, tick == 0 ? "axis" : "grid");
            svg.text(xs.at(tick), bottom + 16, SECONDS.tick(tick, xs.places()), "t3", "middle");
        }
        for (int i = 0; i < rows.size(); i++) {
            double barTop = top + i * BAR_PITCH;
            svg.text(left - 12, barTop + BAR / 2 + 4, labels.get(i), "t2", "end");
            double[] row = stretches[i];
            if (Arrays.stream(row).anyMatch(Double::isNaN)) {
                svg.text(left + 6, barTop + BAR / 2 + 4, "phases not recorded", "t3", null);
                continue;
            }
            double start = 0;
            for (int j = 0; j < row.length; j++) {
                double from = xs.at(start);
                boolean last = j == row.length - 1;
                // A 2 px gap in the background's color separates each phase from the next
                double width = Math.max(xs.at(start + row[j]) - from - (last ? 0 : 2), 0.5);
                String tooltip = labels.get(i) + ", " + phases.get(j).label() + ": " + SECONDS.format(row[j]);
                if (last) {
                    svg.bar(from, barTop, width, BAR, swatches.get(j), tooltip);
                } else {
                    svg.rect(from, barTop, width, BAR, swatches.get(j), tooltip);
                }
                start += row[j];
            }
            if (!Double.isNaN(totals[i])) {
                svg.text(xs.at(start) + 8, barTop + BAR / 2 + 4, SECONDS.format(totals[i]), "t1", null);
            }
        }
        return bottom + 34;
    }

    /** The median length of each phase over the runs, in seconds; NaN where no run recorded both its ends. */
    static double[] stretches(List<Result> runs, List<Report.Phase> phases) {
        double[] medians = new double[phases.size()];
        for (int j = 0; j < phases.size(); j++) {
            List<Double> lengths = new ArrayList<>();
            for (Result run : runs) {
                double end = run.at(phases.get(j).endsAt());
                double start = j == 0 ? 0 : run.at(phases.get(j - 1).endsAt());
                if (!Double.isNaN(start) && !Double.isNaN(end)) {
                    lengths.add((end - start) / 1000);
                }
            }
            medians[j] = median(lengths);
        }
        return medians;
    }

    /** A row of color swatches, each with its name. Returns the y below it. */
    private static double legend(Svg svg, double y, List<String> names, List<String> swatches) {
        double x = 0;
        for (int i = 0; i < names.size(); i++) {
            double width = textWidth(names.get(i)) + 34;
            if (x > 0 && x + width > WIDTH) {
                x = 0;
                y += 20;
            }
            svg.swatch(x, y, swatches.get(i));
            svg.text(x + 16, y + 9.5, names.get(i), "t2", null);
            x += width;
        }
        return y + 28;
    }

    /** What a session ran, on what, and when, for its charts' subtitles. */
    private static List<String> about(Results results) {
        List<String> lines = new ArrayList<>();
        List<String> setup = new ArrayList<>();
        if (results.minecraft() != null) {
            setup.add("Minecraft " + results.minecraft());
        }
        if (results.java() != null) {
            setup.add("Java " + results.java());
        }
        if (results.machine() != null) {
            setup.add(results.machine());
        }
        if (!setup.isEmpty()) {
            lines.add(String.join(" · ", setup));
        }
        List<String> session = new ArrayList<>();
        if (results.startedAt() != null) {
            session.add("Started " + when(results.startedAt()));
        }
        if (results.revision() != null) {
            session.add((session.isEmpty() ? "Built" : "built") + " from " + FULL_HASH.matcher(results.revision()).replaceAll("$1"));
        }
        if (!session.isEmpty()) {
            lines.add(String.join(", ", session));
        }
        return lines;
    }

    private static String when(String instant) {
        try {
            return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'", Locale.ROOT).withZone(ZoneOffset.UTC).format(Instant.parse(instant));
        } catch (DateTimeParseException e) {
            return instant;
        }
    }

    private static Chart write(Svg svg, Path file) throws IOException {
        Files.writeString(file, svg.document(), StandardCharsets.UTF_8);
        return new Chart(file, svg.title());
    }

    static double median(List<Double> values) {
        if (values.isEmpty()) {
            return Double.NaN;
        }
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int middle = sorted.size() / 2;
        return sorted.size() % 2 == 1 ? sorted.get(middle) : (sorted.get(middle - 1) + sorted.get(middle)) / 2;
    }

    private static double widest(List<String> labels) {
        return labels.stream().mapToDouble(Charts::textWidth).max().orElse(0);
    }

    /** About how wide 12 px text is in a proportional sans-serif face, for laying out labels without measuring them. */
    static double textWidth(String text) {
        return text.length() * 12 * 0.58;
    }

    /** Orders names with numbers in them by value, so fabric50 comes before fabric200. */
    static int natural(String a, String b) {
        int i = 0;
        int j = 0;
        while (i < a.length() && j < b.length()) {
            char x = a.charAt(i);
            char y = b.charAt(j);
            if (Character.isDigit(x) && Character.isDigit(y)) {
                int startI = i;
                int startJ = j;
                while (i < a.length() && Character.isDigit(a.charAt(i))) {
                    i++;
                }
                while (j < b.length() && Character.isDigit(b.charAt(j))) {
                    j++;
                }
                int order = new BigInteger(a.substring(startI, i)).compareTo(new BigInteger(b.substring(startJ, j)));
                if (order != 0) {
                    return order;
                }
            } else {
                if (x != y) {
                    return Character.compare(x, y);
                }
                i++;
                j++;
            }
        }
        return Integer.compare(a.length() - i, b.length() - j);
    }

    private static String string(JsonObject object, String key) {
        JsonElement value = object.get(key);
        return value == null || value.isJsonNull() ? null : value.getAsString();
    }

    /** Maps values onto positions, between round ticks. */
    record Scale(double low, double high, double step, double from, double to) {
        /** Round ticks around the values, which needn't include zero: right for dots, whose place shows the value. */
        static Scale around(double min, double max, double from, double to, boolean whole) {
            if (!(max > min)) {
                double pad = whole ? 1 : min == 0 ? 1 : Math.abs(min) * 0.1;
                min -= pad;
                max += pad;
            }
            double step = step((max - min) / 4, whole);
            return new Scale(Math.floor(min / step) * step, Math.ceil(max / step) * step, step, from, to);
        }

        /** Round ticks from zero, for bars whose length shows the value. */
        static Scale fromZero(double max, double from, double to) {
            double step = step(max > 0 ? max / 4 : 0.25, false);
            return new Scale(0, Math.max(step, Math.ceil(max / step) * step), step, from, to);
        }

        /** 1, 2, 2.5 or 5 times a power of ten: a round step near the rough one. */
        static double step(double rough, boolean whole) {
            double power = Math.pow(10, Math.floor(Math.log10(rough)));
            double fraction = rough / power;
            double nice;
            if (fraction <= 1) {
                nice = 1;
            } else if (fraction <= 2) {
                nice = 2;
            } else if (fraction <= 2.5 && !(whole && power < 10)) {
                nice = 2.5;
            } else if (fraction <= 5) {
                nice = 5;
            } else {
                nice = 10;
            }
            return whole ? Math.max(1, nice * power) : nice * power;
        }

        double at(double value) {
            return from + (to - from) * (value - low) / (high - low);
        }

        List<Double> ticks() {
            List<Double> ticks = new ArrayList<>();
            long count = Math.round((high - low) / step);
            for (long i = 0; i <= count; i++) {
                ticks.add(Math.round((low + i * step) * 1e9) / 1e9);
            }
            return ticks;
        }

        /** The decimal places the ticks need. */
        int places() {
            int places = 0;
            while (places < 6) {
                double scaled = step * Math.pow(10, places);
                if (Math.abs(scaled - Math.rint(scaled)) < 1e-6) {
                    break;
                }
                places++;
            }
            return places;
        }
    }

    /** One SVG document, built up mark by mark. Classes in its style sheet carry all the colors. */
    static final class Svg {
        private final StringBuilder marks = new StringBuilder();
        private final String title;
        private final double top;
        private double height;
        private String description = "";

        Svg(String title, List<String> subtitle) {
            this.title = title;
            text(0, 16, title, "title", null);
            double y = 16;
            for (String line : subtitle) {
                y += 19;
                text(0, y, line, "t2", null);
            }
            top = y + 24;
            height = top;
        }

        String title() {
            return title;
        }

        /** Where a chart's own marks start, below its title. */
        double top() {
            return top;
        }

        void height(double height) {
            this.height = height;
        }

        /** What the chart shows, for screen readers. */
        void description(String description) {
            this.description = description;
        }

        void text(double x, double y, String text, String classes, String anchor) {
            marks.append("<text x=\"").append(n(x)).append("\" y=\"").append(n(y)).append('"');
            if (classes != null) {
                marks.append(" class=\"").append(classes).append('"');
            }
            if (anchor != null) {
                marks.append(" text-anchor=\"").append(anchor).append('"');
            }
            marks.append('>').append(escape(text)).append("</text>\n");
        }

        void line(double x1, double y1, double x2, double y2, String classes) {
            shape("line", "x1=\"" + n(x1) + "\" y1=\"" + n(y1) + "\" x2=\"" + n(x2) + "\" y2=\"" + n(y2) + "\"", classes, null);
        }

        void rect(double x, double y, double width, double height, String classes, String tooltip) {
            shape("rect", "x=\"" + n(x) + "\" y=\"" + n(y) + "\" width=\"" + n(width) + "\" height=\"" + n(height) + "\"", classes, tooltip);
        }

        void swatch(double x, double y, String classes) {
            shape("rect", "x=\"" + n(x) + "\" y=\"" + n(y) + "\" width=\"10\" height=\"10\" rx=\"2\"", classes, null);
        }

        /** A bar whose right end, where its value is, is rounded, and whose left end sits square on the baseline. */
        void bar(double x, double y, double width, double height, String classes, String tooltip) {
            double r = Math.min(4, Math.min(width, height / 2));
            String d = "M" + n(x) + "," + n(y) + "h" + n(width - r) + "a" + n(r) + "," + n(r) + " 0 0 1 " + n(r) + "," + n(r)
                    + "v" + n(height - 2 * r) + "a" + n(r) + "," + n(r) + " 0 0 1 " + n(-r) + "," + n(r) + "h" + n(-(width - r)) + "z";
            shape("path", "d=\"" + d + "\"", classes, tooltip);
        }

        void circle(double x, double y, double r, String classes, String tooltip) {
            shape("circle", "cx=\"" + n(x) + "\" cy=\"" + n(y) + "\" r=\"" + n(r) + "\"", classes, tooltip);
        }

        void polyline(List<double[]> points, String classes) {
            if (points.size() < 2) {
                return;
            }
            StringBuilder list = new StringBuilder();
            for (double[] point : points) {
                list.append(list.isEmpty() ? "" : " ").append(n(point[0])).append(',').append(n(point[1]));
            }
            shape("polyline", "points=\"" + list + "\"", classes, null);
        }

        private void shape(String element, String attributes, String classes, String tooltip) {
            marks.append('<').append(element).append(' ').append(attributes).append(" class=\"").append(classes).append('"');
            if (tooltip == null) {
                marks.append("/>\n");
            } else {
                marks.append("><title>").append(escape(tooltip)).append("</title></").append(element).append(">\n");
            }
        }

        String document() {
            double width = WIDTH + 2 * MARGIN;
            double fullHeight = Math.ceil(height + 2 * MARGIN);
            StringBuilder svg = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
            svg.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(n(width)).append("\" height=\"").append(n(fullHeight))
                    .append("\" viewBox=\"").append(n(-MARGIN)).append(' ').append(n(-MARGIN)).append(' ').append(n(width)).append(' ')
                    .append(n(fullHeight)).append("\" role=\"img\" aria-labelledby=\"title desc\">\n");
            svg.append("<title id=\"title\">").append(escape(title)).append("</title>\n");
            svg.append("<desc id=\"desc\">").append(escape(description)).append("</desc>\n");
            svg.append("<style>").append(style()).append("</style>\n");
            svg.append("<rect class=\"bg\" x=\"").append(n(-MARGIN)).append("\" y=\"").append(n(-MARGIN)).append("\" width=\"").append(n(width))
                    .append("\" height=\"").append(n(fullHeight)).append("\" rx=\"8\"/>\n");
            return svg.append(marks).append("</svg>\n").toString();
        }

        /** Light colors, and dark ones when the viewer's system is set to dark, on a background of the chart's own. */
        private static String style() {
            StringBuilder css = new StringBuilder();
            css.append("svg{").append(tokens(false)).append('}')
                    .append("@media (prefers-color-scheme:dark){svg{").append(tokens(true)).append("}}")
                    .append("text{font-family:-apple-system,BlinkMacSystemFont,\"Segoe UI\",\"Noto Sans\",Helvetica,Arial,sans-serif;")
                    .append("font-size:12px;fill:var(--muted)}")
                    .append(".title{font-size:15px;font-weight:600;fill:var(--ink)}.h{font-size:13px;font-weight:600}")
                    .append(".t1{fill:var(--ink)}.t2{fill:var(--ink2)}.t3{fill:var(--muted)}.bg{fill:var(--surface)}")
                    .append(".grid{stroke:var(--grid);stroke-width:1}.axis{stroke:var(--axis);stroke-width:1}")
                    .append(".median{stroke:var(--ink2);stroke-width:2;stroke-linecap:round}.dot{fill-opacity:.5}")
                    .append(".ring{stroke:var(--surface);stroke-width:2}");
            for (int i = 1; i <= LIGHT_SERIES.length; i++) {
                css.append(".s").append(i).append("{fill:var(--s").append(i).append(")}")
                        .append(".l").append(i).append("{fill:none;stroke:var(--s").append(i)
                        .append(");stroke-width:2;stroke-linecap:round;stroke-linejoin:round}");
            }
            return css.toString();
        }

        private static String tokens(boolean dark) {
            StringBuilder tokens = new StringBuilder()
                    .append("--surface:").append(dark ? "#1a1a19" : "#fcfcfb")
                    .append(";--ink:").append(dark ? "#f0efec" : "#0b0b0b")
                    .append(";--ink2:").append(dark ? "#c3c2b7" : "#52514e")
                    .append(";--muted:#898781")
                    .append(";--grid:").append(dark ? "#2c2c2a" : "#e1e0d9")
                    .append(";--axis:").append(dark ? "#383835" : "#c3c2b7");
            String[] series = dark ? DARK_SERIES : LIGHT_SERIES;
            for (int i = 0; i < series.length; i++) {
                tokens.append(";--s").append(i + 1).append(':').append(series[i]);
            }
            return tokens.toString();
        }

        /** A coordinate, to a tenth of a pixel. */
        static String n(double value) {
            String text = String.format(Locale.ROOT, "%.1f", value);
            if (text.equals("-0.0")) {
                return "0";
            }
            return text.endsWith(".0") ? text.substring(0, text.length() - 2) : text;
        }

        static String escape(String text) {
            return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
        }
    }
}
