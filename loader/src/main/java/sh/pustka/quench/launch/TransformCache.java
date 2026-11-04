package sh.pustka.quench.launch;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Patched class bytes kept between launches, so a warm launch with the same game, loader and
 * patches skips transforming. Classes the patches left unchanged are recorded too, so they skip
 * the patches next time as well.
 *
 * <p>Each cache key gets a directory holding one packed file, memory-mapped when opened, so
 * cached bytes live in the OS page cache rather than on the heap. New entries are saved at
 * shutdown into a new file that is renamed into place in one step: a crash loses only that
 * session's entries. Each save gets the next number ({@code classes.<n>.pack}) instead of
 * replacing the old file, because Windows refuses to replace a file that is mapped.
 */
final class TransformCache {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    private static final int MAGIC = 0x51544331; // "QTC1"
    private static final int FORMAT = 1;
    private static final Pattern PACK = Pattern.compile("classes\\.(\\d+)\\.pack");
    /** The current key's directory and the one before it; older ones are deleted. */
    private static final int KEEP_KEYS = 2;

    /** What the cache knows about one class. */
    sealed interface Entry permits Unchanged, Patched {
    }

    /** The patches ran on this class and changed nothing. */
    record Unchanged() implements Entry {
    }

    /** The class's patched bytes, read-only. */
    record Patched(ByteBuffer bytes) implements Entry {
    }

    static final Entry UNCHANGED = new Unchanged();
    /** Marks an unchanged class among new entries, where values can't be null. */
    private static final byte[] UNCHANGED_BYTES = new byte[0];

    private final Path directory;
    private final int generation;
    private final Map<String, Entry> stored;
    private final Map<String, byte[]> added = new ConcurrentHashMap<>();

    private TransformCache(Path directory, int generation, Map<String, Entry> stored) {
        this.directory = directory;
        this.generation = generation;
        this.stored = stored;
    }

    /** A cache that remembers nothing, for when caching is off. */
    static TransformCache disabled() {
        return new TransformCache(null, 0, Map.of());
    }

    /**
     * Opens the cache for this key under {@code root}, creating it if needed, and deletes cache
     * directories for older keys. Any problem reading it leaves an empty cache, never an error.
     */
    static TransformCache open(Path root, String key) {
        Path directory = root.resolve(key);
        try {
            Files.createDirectories(directory);
            // The directory's time says which keys were used last, for pruning
            Files.setLastModifiedTime(directory, FileTime.fromMillis(System.currentTimeMillis()));
            prune(root, directory);
        } catch (IOException e) {
            LOGGER.warn("Transform cache unavailable at {}; continuing without it", directory, e);
            return disabled();
        }

        deleteLeftoverTempFiles(directory);
        List<Path> packs = packs(directory);
        if (packs.isEmpty()) {
            return new TransformCache(directory, 0, Map.of());
        }
        Path newest = packs.getLast();
        // Older generations are left over from earlier saves. Another running game may still have
        // one mapped, in which case it stays until a later launch.
        for (Path old : packs.subList(0, packs.size() - 1)) {
            deleteQuietly(old);
        }
        try {
            Map<String, Entry> stored = read(newest);
            LOGGER.info("Transform cache: {} classes from {}", stored.size(), newest);
            return new TransformCache(directory, generation(newest), stored);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Transform cache file {} is unreadable; starting it again", newest, e);
            deleteQuietly(newest);
            return new TransformCache(directory, generation(newest), Map.of());
        }
    }

    /** The cached result for a class, or null if the cache has never seen it. */
    Entry get(String className) {
        byte[] fresh = added.get(className);
        if (fresh != null) {
            return fresh == UNCHANGED_BYTES ? UNCHANGED : new Patched(ByteBuffer.wrap(fresh).asReadOnlyBuffer());
        }
        return stored.get(className);
    }

    /** Remembers what the patches made of a class; {@code patched} is null if they changed nothing. */
    void put(String className, byte[] patched) {
        if (directory != null) {
            added.put(className, patched == null ? UNCHANGED_BYTES : patched);
        }
    }

    /** Writes this session's new entries, together with the stored ones, into the next pack file. */
    synchronized void save() {
        if (directory == null || added.isEmpty()) {
            return;
        }
        Map<String, Object> all = new TreeMap<>();
        stored.forEach((name, entry) -> all.put(name, entry));
        all.putAll(added);
        try {
            Path temp = Files.createTempFile(directory, "classes.", ".tmp");
            try {
                write(temp, all);
                Path target = moveToNextGeneration(temp);
                LOGGER.info("Transform cache: saved {} new classes to {}", added.size(), target);
                added.clear();
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException e) {
            LOGGER.warn("Couldn't save the transform cache in {}", directory, e);
        }
    }

    /**
     * The cache key: changes whenever anything that affects patching does. It covers the format,
     * the Java version (the Class-File API computes stack maps), every class source (game, loader,
     * and later mods) and every patch.
     *
     * @param fullHash hash whole files instead of path, size and modification time
     */
    static String key(List<Path> sources, List<ClassPatch> patches, boolean fullHash) {
        MessageDigest digest = sha256();
        update(digest, "quench transform cache " + FORMAT);
        update(digest, "java " + System.getProperty("java.version"));
        List<Path> sorted = new ArrayList<>(sources);
        sorted.sort(Comparator.comparing(Path::toString));
        for (Path source : sorted) {
            update(digest, "source " + fingerprint(source, fullHash));
        }
        for (ClassPatch patch : patches) {
            update(digest, "patch " + patch.className() + " " + patch.description());
        }
        return HexFormat.of().formatHex(digest.digest()).substring(0, 16);
    }

    /** A jar or directory's identity: path, size and modification time, or a hash of its contents. */
    static String fingerprint(Path source, boolean fullHash) {
        try {
            if (Files.isDirectory(source)) {
                StringBuilder all = new StringBuilder(source.toAbsolutePath().toString());
                try (Stream<Path> files = Files.walk(source)) {
                    for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                        all.append('|').append(source.relativize(file)).append('=').append(fingerprint(file, fullHash));
                    }
                }
                return all.toString();
            }
            if (fullHash) {
                MessageDigest digest = sha256();
                try (InputStream in = Files.newInputStream(source)) {
                    byte[] buffer = new byte[64 * 1024];
                    for (int read; (read = in.read(buffer)) != -1; ) {
                        digest.update(buffer, 0, read);
                    }
                }
                return source.toAbsolutePath() + ":sha256=" + HexFormat.of().formatHex(digest.digest());
            }
            BasicFileAttributes attributes = Files.readAttributes(source, BasicFileAttributes.class);
            return source.toAbsolutePath() + ":" + attributes.size() + ":" + attributes.lastModifiedTime().toMillis();
        } catch (IOException e) {
            throw new UncheckedIOException("Couldn't fingerprint " + source, e);
        }
    }

    // File format: magic, format, entry count, then per entry the name (length + UTF-8), whether
    // it's patched, and its offset and length in the data that follows the index.

    private static void write(Path file, Map<String, Object> entries) throws IOException {
        try (OutputStream stream = Files.newOutputStream(file);
             DataOutputStream out = new DataOutputStream(new BufferedOutputStream(stream, 1 << 16))) {
            out.writeInt(MAGIC);
            out.writeInt(FORMAT);
            out.writeInt(entries.size());
            long offset = 0;
            for (Map.Entry<String, Object> entry : entries.entrySet()) {
                byte[] name = entry.getKey().getBytes(StandardCharsets.UTF_8);
                int length = length(entry.getValue());
                out.writeInt(name.length);
                out.write(name);
                out.writeBoolean(length >= 0);
                out.writeLong(offset);
                out.writeInt(Math.max(length, 0));
                offset += Math.max(length, 0);
            }
            for (Object value : entries.values()) {
                if (value instanceof byte[] bytes) {
                    out.write(bytes);
                } else if (value instanceof Patched patched) {
                    ByteBuffer bytes = patched.bytes().duplicate();
                    byte[] copy = new byte[bytes.remaining()];
                    bytes.get(copy);
                    out.write(copy);
                }
            }
            out.flush();
            // Written fully before the rename, so the file a later launch maps is never partial
            try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
        }
    }

    /** Bytes for a patched entry, or -1 for an unchanged one. */
    private static int length(Object value) {
        if (value instanceof byte[] bytes) {
            return bytes == UNCHANGED_BYTES ? -1 : bytes.length;
        }
        return value instanceof Patched patched ? patched.bytes().remaining() : -1;
    }

    private static Map<String, Entry> read(Path file) throws IOException {
        MappedByteBuffer map;
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            // The mapping outlives the channel, which is all the cache needs
            map = channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size());
        }
        if (map.getInt() != MAGIC || map.getInt() != FORMAT) {
            throw new IOException("Not a Quench transform cache, or an older format");
        }
        int count = map.getInt();
        String[] names = new String[count];
        boolean[] patched = new boolean[count];
        long[] offsets = new long[count];
        int[] lengths = new int[count];
        for (int i = 0; i < count; i++) {
            byte[] name = new byte[map.getInt()];
            map.get(name);
            names[i] = new String(name, StandardCharsets.UTF_8);
            patched[i] = map.get() != 0;
            offsets[i] = map.getLong();
            lengths[i] = map.getInt();
        }
        int dataStart = map.position();
        Map<String, Entry> entries = new HashMap<>(count * 2);
        for (int i = 0; i < count; i++) {
            entries.put(names[i], patched[i]
                    ? new Patched(map.slice(Math.toIntExact(dataStart + offsets[i]), lengths[i]).asReadOnlyBuffer())
                    : UNCHANGED);
        }
        return entries;
    }

    /** Renames the finished file to the first unused generation number after the newest one. */
    private Path moveToNextGeneration(Path temp) throws IOException {
        List<Path> packs = packs(directory);
        int next = Math.max(generation, packs.isEmpty() ? 0 : generation(packs.getLast())) + 1;
        for (int attempt = 0; attempt < 10; attempt++, next++) {
            Path target = directory.resolve("classes." + next + ".pack");
            if (Files.exists(target)) {
                continue; // Another game saved this generation first
            }
            try {
                return Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                if (!Files.exists(target)) {
                    throw e;
                }
            }
        }
        throw new IOException("No free generation number for the transform cache in " + directory);
    }

    /** Pack files in a key directory, oldest generation first. */
    private static List<Path> packs(Path directory) {
        List<Path> packs = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory)) {
            for (Path file : files) {
                if (PACK.matcher(file.getFileName().toString()).matches()) {
                    packs.add(file);
                }
            }
        } catch (IOException e) {
            return List.of();
        }
        packs.sort(Comparator.comparingInt(TransformCache::generation));
        return packs;
    }

    /** Temp files from saves that crashed before their rename. Only called on open, never during a save. */
    private static void deleteLeftoverTempFiles(Path directory) {
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "*.tmp")) {
            files.forEach(TransformCache::deleteQuietly);
        } catch (IOException e) {
            // Nothing to clean, or not readable; neither stops the cache
        }
    }

    private static int generation(Path pack) {
        Matcher matcher = PACK.matcher(pack.getFileName().toString());
        return matcher.matches() ? Integer.parseInt(matcher.group(1)) : 0;
    }

    /** Keeps the current key's directory and the most recently used other one, deleting the rest. */
    private static void prune(Path root, Path current) throws IOException {
        List<Path> others = new ArrayList<>();
        try (DirectoryStream<Path> directories = Files.newDirectoryStream(root, Files::isDirectory)) {
            for (Path directory : directories) {
                if (!directory.equals(current)) {
                    others.add(directory);
                }
            }
        }
        others.sort(Comparator.comparing(TransformCache::lastModified).reversed());
        for (Path old : others.subList(Math.min(KEEP_KEYS - 1, others.size()), others.size())) {
            try (Stream<Path> files = Files.walk(old)) {
                files.sorted(Comparator.reverseOrder()).forEach(TransformCache::deleteQuietly);
            }
        }
    }

    private static FileTime lastModified(Path path) {
        try {
            return Files.getLastModifiedTime(path);
        } catch (IOException e) {
            return FileTime.fromMillis(0);
        }
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            // Still mapped or locked by another game; a later launch removes it
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every JVM ships SHA-256", e);
        }
    }

    private static void update(MessageDigest digest, String text) {
        digest.update(text.getBytes(StandardCharsets.UTF_8));
        digest.update((byte) '\n');
    }
}
