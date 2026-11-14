package sh.pustka.tongs.sources;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Where each line of Minecraft's compiled code ends up in the decompiled sources, per top-level
 * class. Nested classes and lambdas share their top-level class's source file, so they share
 * its map too.
 *
 * <p>Stored as text, one class per line: its internal name, then {@code original:decompiled}
 * pairs, sorted by original line.
 */
public final class LineMap {
    private static final String HEADER = "# Tongs line map 1";

    /** Per top-level class: original lines, sorted, and the decompiled line each maps to, at the same index. */
    private final Map<String, int[][]> classes;

    private LineMap(Map<String, int[][]> classes) {
        this.classes = classes;
    }

    /**
     * @param mappings per top-level class's internal name, pairs of original and decompiled
     *                 lines, as Vineflower reports them: {@code [original, decompiled, original, ...]}
     */
    public static LineMap of(Map<String, int[]> mappings) {
        Map<String, int[][]> classes = new TreeMap<>();
        mappings.forEach((name, pairs) -> {
            TreeMap<Integer, Integer> sorted = new TreeMap<>();
            for (int i = 0; i + 1 < pairs.length; i += 2) {
                // An original line can appear twice when a statement is split; its first place wins
                sorted.putIfAbsent(pairs[i], pairs[i + 1]);
            }
            int[] original = new int[sorted.size()];
            int[] decompiled = new int[sorted.size()];
            int i = 0;
            for (Map.Entry<Integer, Integer> entry : sorted.entrySet()) {
                original[i] = entry.getKey();
                decompiled[i] = entry.getValue();
                i++;
            }
            classes.put(name, new int[][]{original, decompiled});
        });
        return new LineMap(classes);
    }

    public static LineMap read(Path file) throws IOException {
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        if (lines.isEmpty() || !lines.get(0).equals(HEADER)) {
            throw new IOException(file + " isn't a Tongs line map");
        }
        Map<String, int[]> mappings = new TreeMap<>();
        for (String line : lines.subList(1, lines.size())) {
            if (line.isBlank()) {
                continue;
            }
            String[] parts = line.split(" ");
            int[] pairs = new int[(parts.length - 1) * 2];
            for (int i = 1; i < parts.length; i++) {
                int colon = parts[i].indexOf(':');
                pairs[(i - 1) * 2] = Integer.parseInt(parts[i], 0, colon, 10);
                pairs[(i - 1) * 2 + 1] = Integer.parseInt(parts[i], colon + 1, parts[i].length(), 10);
            }
            mappings.put(parts[0], pairs);
        }
        return of(mappings);
    }

    public void write(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(file.getParent(), file.getFileName().toString(), ".part");
        try {
            try (BufferedWriter out = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                out.write(HEADER);
                out.write('\n');
                for (Map.Entry<String, int[][]> entry : classes.entrySet()) {
                    out.write(entry.getKey());
                    int[] original = entry.getValue()[0];
                    int[] decompiled = entry.getValue()[1];
                    for (int i = 0; i < original.length; i++) {
                        out.write(' ');
                        out.write(Integer.toString(original[i]));
                        out.write(':');
                        out.write(Integer.toString(decompiled[i]));
                    }
                    out.write('\n');
                }
            }
            Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public int classCount() {
        return classes.size();
    }

    /** Whether the map has lines for this class or the top-level class it's nested in. */
    public boolean covers(String className) {
        return classes.containsKey(topLevel(className));
    }

    /**
     * The decompiled line for a line of the class's compiled code. A line the decompiler didn't
     * report, such as one whose statement it merged into the next, goes to the next line it did,
     * as Fabric Loom does; one past the last goes to the last. Classes the map doesn't cover keep
     * their lines.
     *
     * @param className the class's internal name, such as {@code net/minecraft/Foo$Bar}
     */
    public int map(String className, int line) {
        int[][] lines = classes.get(topLevel(className));
        if (lines == null || line <= 0 || lines[0].length == 0) {
            return line;
        }
        int[] original = lines[0];
        int index = Arrays.binarySearch(original, line);
        if (index < 0) {
            index = -index - 1;
            if (index == original.length) {
                index = original.length - 1;
            }
        }
        return lines[1][index];
    }

    /** {@code net/minecraft/Foo} for {@code net/minecraft/Foo$Bar$1}: the class whose source file holds it. */
    static String topLevel(String className) {
        int slash = className.lastIndexOf('/');
        int dollar = className.indexOf('$', slash + 1);
        return dollar < 0 ? className : className.substring(0, dollar);
    }
}
