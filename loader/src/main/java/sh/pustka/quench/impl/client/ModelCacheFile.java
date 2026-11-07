package sh.pustka.quench.impl.client;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The model cache's file: a header, a table of every string the sections use, then the sections
 * themselves, which {@link CachedModels}, {@link CachedGeometry} and {@link ModelCache} encode.
 * Each section is kept as its own bytes, so one that can't be used doesn't spoil the others.
 *
 * <p>The file, big-endian: {@code "QMDL"}, the format version, the cache key, the number of
 * strings and each as length-prefixed UTF-8, then the number of sections and each as its length
 * and bytes. An empty section means nothing was cached for it.
 */
final class ModelCacheFile {
    static final int MAGIC = 0x514D444C;
    static final int VERSION = 1;

    /** The sections, in the order they're written. */
    enum Section {
        MODELS, GEOMETRY_TABLES, GEOMETRY, ITEM_LAYERS, GROUPS
    }

    /** What a file held: its strings, and each section's bytes, empty if it had none. */
    record Contents(String[] strings, Map<Section, ByteBuffer> sections) {
        ByteBuffer section(Section section) {
            ByteBuffer bytes = sections.get(section);
            return bytes == null ? ByteBuffer.allocate(0) : bytes.duplicate();
        }
    }

    private ModelCacheFile() {
    }

    /** Strings written once, as they're first used, and referred to by number. */
    static final class Strings {
        private final Map<String, Integer> ids = new HashMap<>();
        private final List<String> strings = new ArrayList<>();

        int id(String string) {
            Integer id = ids.get(string);
            if (id == null) {
                id = strings.size();
                ids.put(string, id);
                strings.add(string);
            }
            return id;
        }

        List<String> all() {
            return strings;
        }
    }

    /** Writes the file next to where it goes, then moves it into place in one step. */
    static void write(Path file, String key, Strings strings, Map<Section, byte[]> sections) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(sections.values().stream().mapToInt(s -> s.length).sum() + 64 * strings.all().size());
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            writeString(out, key);
            out.writeInt(strings.all().size());
            for (String string : strings.all()) {
                writeString(out, string);
            }
            out.writeInt(Section.values().length);
            for (Section section : Section.values()) {
                byte[] data = sections.getOrDefault(section, new byte[0]);
                out.writeInt(data.length);
                out.write(data);
            }
        }
        Files.createDirectories(file.getParent());
        // Named by the clock, not by Files.createTempFile, whose random names start SecureRandom
        Path temp = file.resolveSibling(file.getFileName() + "." + Long.toHexString(System.nanoTime()) + ".tmp");
        try {
            Files.write(temp, bytes.toByteArray());
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /**
     * Reads a file, or returns null if it isn't one of this version for this key. A file that's cut
     * short or otherwise broken throws.
     */
    static Contents read(Path file, String key) throws IOException {
        ByteBuffer data = ByteBuffer.wrap(Files.readAllBytes(file));
        try {
            if (data.getInt() != MAGIC || data.getInt() != VERSION || !readString(data).equals(key)) {
                return null;
            }
            String[] strings = new String[count(data)];
            for (int i = 0; i < strings.length; i++) {
                strings[i] = readString(data);
            }
            int sectionCount = count(data);
            Map<Section, ByteBuffer> sections = new HashMap<>();
            for (int i = 0; i < sectionCount; i++) {
                int length = count(data);
                ByteBuffer section = data.slice(data.position(), length);
                data.position(data.position() + length);
                if (i < Section.values().length) {
                    sections.put(Section.values()[i], section);
                }
            }
            return new Contents(strings, sections);
        } catch (RuntimeException e) {
            throw new IOException("Model cache file " + file + " is broken", e);
        }
    }

    /**
     * A count or length, which a broken file could make negative or too big. Everything counted
     * takes at least a byte, so there can't be more of them than bytes left.
     */
    static int count(ByteBuffer data) {
        int count = data.getInt();
        if (count < 0 || count > data.remaining()) {
            throw new IllegalStateException("Implausible count " + count);
        }
        return count;
    }

    private static void writeString(DataOutputStream out, String string) throws IOException {
        byte[] utf8 = string.getBytes(StandardCharsets.UTF_8);
        out.writeInt(utf8.length);
        out.write(utf8);
    }

    private static String readString(ByteBuffer data) {
        int length = count(data);
        String string = new String(data.array(), data.arrayOffset() + data.position(), length, StandardCharsets.UTF_8);
        data.position(data.position() + length);
        return string;
    }

    /** A growable buffer for a section, written big-endian like the rest of the file. */
    static final class Out {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final DataOutputStream out = new DataOutputStream(bytes);

        Out writeInt(int value) {
            try {
                out.writeInt(value);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return this;
        }

        Out writeLong(long value) {
            try {
                out.writeLong(value);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return this;
        }

        Out writeFloat(float value) {
            try {
                out.writeFloat(value);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return this;
        }

        Out writeByte(int value) {
            try {
                out.writeByte(value);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return this;
        }

        int size() {
            return bytes.size();
        }

        byte[] toByteArray() {
            return bytes.toByteArray();
        }
    }
}
