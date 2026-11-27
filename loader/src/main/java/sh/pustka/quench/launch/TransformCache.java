package sh.pustka.quench.launch;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.ByteBuffer;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Every class the game class loader defines, kept between launches as the loader defines it:
 * patched by Quench, or as it is in its jar. A warm launch with the same game, loader, mods and
 * patches defines each class straight from here, without finding it among the jars, reading and
 * inflating it, or patching it. Classes Mixin reads without defining, such as the Mixin classes
 * themselves, are kept too. So are classes none of the loader's jars have, which come from the
 * parent class loader, so they aren't looked for in every jar again.
 *
 * <p>Each cache key gets a directory holding one packed file, memory-mapped when opened. Its
 * index is a hash table that lookups read in place, so opening the cache costs nothing per class,
 * and cached bytes stay in the OS page cache rather than on the heap. While the game runs only
 * each new class's name and jar are remembered (and Quench's patched bytes, which are few); at
 * shutdown the classes are read back from their jars and saved, with the stored ones, into a new
 * file that is renamed into place in one step, so a crash loses only that session's entries.
 * Each save gets the next number ({@code classes.<n>.pack}) instead of replacing the old file,
 * because Windows refuses to replace a file that is mapped.
 */
final class TransformCache {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    private static final int MAGIC = 0x51544331; // "QTC1"
    private static final int FORMAT = 3;
    private static final Pattern PACK = Pattern.compile("classes\\.(\\d+)\\.pack");
    /** The current key's directory and the one before it; older ones are deleted. */
    private static final int KEEP_KEYS = 2;
    private static final int ELSEWHERE = 0;
    private static final int AS_FOUND = 1;
    private static final int PATCHED = 2;
    /** An index entry: name hash, name offset and length, kind, source, data offset and length. */
    private static final int ENTRY_BYTES = 7 * Integer.BYTES;

    /** What the cache knows about one class. */
    sealed interface Entry permits Stored, Elsewhere {
    }

    /**
     * A class's bytes as the loader defines them before Mixin, read-only, and the jar or folder it
     * came from.
     *
     * @param patched whether Quench's patches changed it
     */
    record Stored(ByteBuffer bytes, URL source, boolean patched) implements Entry {
    }

    /** None of the loader's jars has the class, so the parent class loader, or Mixin, provides it. */
    record Elsewhere() implements Entry {
    }

    static final Entry ELSEWHERE_ENTRY = new Elsewhere();

    /**
     * A class found this session: its jar or folder and path there, and Quench's patched bytes,
     * or null if the patches left it as it is. Null source and path mark a class found elsewhere.
     */
    private record Added(URL source, String path, byte[] patched) {
    }

    private static final Added ADDED_ELSEWHERE = new Added(null, null, null);

    private final Path directory;
    private final int generation;
    /** The newest pack file, or null if there's none yet. */
    private final Pack pack;
    private final Map<String, Added> added = new ConcurrentHashMap<>();

    private TransformCache(Path directory, int generation, Pack pack) {
        this.directory = directory;
        this.generation = generation;
        this.pack = pack;
    }

    /** A cache that remembers nothing, for when caching is off. */
    static TransformCache disabled() {
        return new TransformCache(null, 0, null);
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
            // Said every launch, it means the key keeps changing
            LOGGER.info("Transform cache: none yet in {}, so classes are read from their jars and saved there at exit", directory);
            return new TransformCache(directory, 0, null);
        }
        Path newest = packs.getLast();
        // Older generations are left over from earlier saves. Another running game may still have
        // one mapped, in which case it stays until a later launch.
        for (Path old : packs.subList(0, packs.size() - 1)) {
            deleteQuietly(old);
        }
        try {
            long start = System.nanoTime();
            Pack pack = Pack.open(newest);
            LOGGER.info("Transform cache: {} classes from {} in {} ms", pack.size(), newest, (System.nanoTime() - start) / 1_000_000);
            return new TransformCache(directory, generation(newest), pack);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Transform cache file {} is unreadable; starting it again", newest, e);
            deleteQuietly(newest);
            return new TransformCache(directory, generation(newest), null);
        }
    }

    /**
     * What the cache stored for a class at launch, or null if it has none. Classes found this
     * session are only saved, not served, since their bytes aren't kept.
     */
    Entry get(String className) {
        return pack == null ? null : pack.get(className);
    }

    /**
     * Remembers a class the loader defines from one of its jars or folders, as it'll be saved.
     *
     * @param source  the jar or folder it's in
     * @param path    its path there
     * @param patched what Quench's patches made of it, or null if they left it as it is
     */
    void putFound(String className, URL source, String path, byte[] patched) {
        if (directory != null) {
            added.put(className, new Added(source, path, patched));
        }
    }

    /**
     * Remembers a class that was read but not defined, as it is in one of the loader's jars or
     * folders, or in none of them if {@code source} is null. A class this session already has an
     * entry for keeps it, since what the loader defined is the better record.
     */
    void putRead(String className, URL source, String path) {
        if (directory != null) {
            added.putIfAbsent(className, source == null ? ADDED_ELSEWHERE : new Added(source, path, null));
        }
    }

    /** Remembers that none of the loader's jars has a class. */
    void putElsewhere(String className) {
        if (directory != null) {
            added.put(className, ADDED_ELSEWHERE);
        }
    }

    /**
     * Writes this session's new entries, together with the stored ones, into the next pack file.
     * The new classes Quench didn't patch are read back from their jars and folders here.
     */
    synchronized void save() {
        if (directory == null || added.isEmpty()) {
            return;
        }
        long start = System.nanoTime();
        Map<String, Entry> all = new TreeMap<>();
        if (pack != null) {
            pack.forEach(all::put);
        }
        Map<String, Added> session = Map.copyOf(added);
        int saved = 0;
        try (Sources sources = new Sources()) {
            for (Map.Entry<String, Added> entry : session.entrySet()) {
                Added found = entry.getValue();
                if (found == ADDED_ELSEWHERE) {
                    all.put(entry.getKey(), ELSEWHERE_ENTRY);
                    saved++;
                    continue;
                }
                byte[] bytes = found.patched() != null ? found.patched() : sources.read(found.source(), found.path());
                if (bytes != null) {
                    all.put(entry.getKey(), new Stored(ByteBuffer.wrap(bytes).asReadOnlyBuffer(), found.source(), found.patched() != null));
                    saved++;
                }
            }
            Path temp = directory.resolve("classes." + Long.toHexString(System.nanoTime()) + ".tmp");
            try {
                write(temp, all);
                Path target = moveToNextGeneration(temp);
                LOGGER.info("Transform cache: saved {} new classes to {} in {} ms", saved, target, (System.nanoTime() - start) / 1_000_000);
                // Classes found while this ran, say by another shutdown hook, wait for the next save
                session.forEach(added::remove);
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Couldn't save the transform cache in {}", directory, e);
        }
    }

    /** The jars and folders classes are read back from as the cache is saved, each jar opened once. */
    private static final class Sources implements AutoCloseable {
        private final Map<String, JarFile> jars = new HashMap<>();

        /** A class's bytes from its jar or folder, or null if it's no longer there. */
        byte[] read(URL source, String path) throws IOException {
            Path file;
            try {
                file = Path.of(source.toURI());
            } catch (URISyntaxException | IllegalArgumentException e) {
                return null;
            }
            if (Files.isDirectory(file)) {
                Path classFile = file.resolve(path);
                return Files.isRegularFile(classFile) ? Files.readAllBytes(classFile) : null;
            }
            JarFile jar = jars.get(source.toString());
            if (jar == null) {
                // Opened as the class loader opens jars, so a multi-release jar gives the same
                // version of a class it did. Signatures aren't checked, since Quench doesn't check them
                jar = new JarFile(file.toFile(), false, ZipFile.OPEN_READ, JarFile.runtimeVersion());
                jars.put(source.toString(), jar);
            }
            ZipEntry entry = jar.getEntry(path);
            if (entry == null) {
                return null;
            }
            try (InputStream in = jar.getInputStream(entry)) {
                return in.readAllBytes();
            }
        }

        @Override
        public void close() throws IOException {
            for (JarFile jar : jars.values()) {
                jar.close();
            }
        }
    }

    /**
     * The cache key: changes whenever anything that affects patching does. It covers the format,
     * the Java version (the Class-File API computes stack maps), every class source (game, loader,
     * and later mods) and every patch.
     *
     * <p>A key that changes from one launch to the next leaves every launch with an empty cache,
     * so the patches go in by class. One class's patches keep their order, since that's the order
     * they're applied in. Patches to different classes don't affect each other, so the order they
     * were listed in doesn't change the key.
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
        List<ClassPatch> byClass = new ArrayList<>(patches);
        // A stable sort: each class's patches stay in the order they're applied
        byClass.sort(Comparator.comparing(ClassPatch::className));
        for (ClassPatch patch : byClass) {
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

    // File format, all big-endian ints unless noted:
    // - magic, format
    // - the number of sources, then each one's URL (length, then UTF-8)
    // - the number of entries; the hash table's size, a power of two at least twice that; the
    //   length in bytes of the names and of the data
    // - the hash table: per slot, an entry's index + 1, or 0 if the slot is free. A name starts
    //   at the slot its spread String.hashCode picks, and takes the next free one on a collision
    // - the entries, ENTRY_BYTES each: the name's String.hashCode, its offset and length among
    //   the names, its kind (elsewhere, as found or patched), its source's index (-1 for
    //   elsewhere), and its bytes' offset and length in the data
    // - the names, UTF-8, then the data

    private static void write(Path file, Map<String, Entry> entries) throws IOException {
        Map<String, Integer> sources = new LinkedHashMap<>();
        for (Entry value : entries.values()) {
            if (value instanceof Stored stored) {
                sources.putIfAbsent(stored.source().toString(), sources.size());
            }
        }
        int count = entries.size();
        int tableSize = tableSize(count);
        int[] table = new int[tableSize];
        byte[][] names = new byte[count][];
        int[] hashes = new int[count];
        long namesLength = 0;
        long dataLength = 0;
        int index = 0;
        for (Map.Entry<String, Entry> entry : entries.entrySet()) {
            names[index] = entry.getKey().getBytes(StandardCharsets.UTF_8);
            hashes[index] = entry.getKey().hashCode();
            int slot = spread(hashes[index]) & (tableSize - 1);
            while (table[slot] != 0) {
                slot = (slot + 1) & (tableSize - 1);
            }
            table[slot] = index + 1;
            namesLength += names[index].length;
            if (entry.getValue() instanceof Stored stored) {
                dataLength += stored.bytes().remaining();
            }
            index++;
        }
        long size = 7L * Integer.BYTES + 4L * tableSize + (long) ENTRY_BYTES * count + namesLength + dataLength;
        for (String source : sources.keySet()) {
            size += Integer.BYTES + source.getBytes(StandardCharsets.UTF_8).length;
        }
        if (size > Integer.MAX_VALUE) {
            throw new IOException("Too many classes for one transform cache file: " + size + " bytes");
        }

        try (OutputStream stream = Files.newOutputStream(file);
             DataOutputStream out = new DataOutputStream(new BufferedOutputStream(stream, 1 << 16))) {
            out.writeInt(MAGIC);
            out.writeInt(FORMAT);
            out.writeInt(sources.size());
            for (String source : sources.keySet()) {
                byte[] url = source.getBytes(StandardCharsets.UTF_8);
                out.writeInt(url.length);
                out.write(url);
            }
            out.writeInt(count);
            out.writeInt(tableSize);
            out.writeInt((int) namesLength);
            out.writeInt((int) dataLength);
            for (int slot : table) {
                out.writeInt(slot);
            }
            int nameOffset = 0;
            int dataOffset = 0;
            index = 0;
            for (Entry value : entries.values()) {
                out.writeInt(hashes[index]);
                out.writeInt(nameOffset);
                out.writeInt(names[index].length);
                nameOffset += names[index].length;
                if (value instanceof Stored stored) {
                    out.writeInt(stored.patched() ? PATCHED : AS_FOUND);
                    out.writeInt(sources.get(stored.source().toString()));
                    out.writeInt(dataOffset);
                    out.writeInt(stored.bytes().remaining());
                    dataOffset += stored.bytes().remaining();
                } else {
                    out.writeInt(ELSEWHERE);
                    out.writeInt(-1);
                    out.writeInt(dataOffset);
                    out.writeInt(0);
                }
                index++;
            }
            for (byte[] name : names) {
                out.write(name);
            }
            byte[] copy = new byte[64 * 1024];
            for (Entry value : entries.values()) {
                if (value instanceof Stored stored) {
                    ByteBuffer bytes = stored.bytes().duplicate();
                    while (bytes.hasRemaining()) {
                        int chunk = Math.min(copy.length, bytes.remaining());
                        bytes.get(copy, 0, chunk);
                        out.write(copy, 0, chunk);
                    }
                }
            }
            out.flush();
            // Written fully before the rename, so the file a later launch maps is never partial
            try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
        }
    }

    /** A power of two at least twice the number of entries, so a lookup soon reaches a free slot. */
    private static int tableSize(int count) {
        int size = 16;
        while (size < 2L * count) {
            size <<= 1;
        }
        return size;
    }

    /** Mixes a hash's high bits into its low ones, which pick the slot, as HashMap does. */
    private static int spread(int hash) {
        return hash ^ (hash >>> 16);
    }

    /**
     * A mapped pack file. Lookups read its hash table and entries in place, so only the classes a
     * launch asks for are ever turned into objects. Opening checks only the file's layout; each
     * entry is checked as it's read, and a damaged one counts as missing rather than failing.
     */
    private static final class Pack {
        private final ByteBuffer map;
        private final URL[] sources;
        private final int count;
        private final int mask;
        private final int tableStart;
        private final int entriesStart;
        private final int namesStart;
        private final int namesLength;
        private final int dataStart;
        private final int dataLength;

        private Pack(ByteBuffer map, URL[] sources, int count, int tableSize, int tableStart, int namesLength, int dataLength) {
            this.map = map;
            this.sources = sources;
            this.count = count;
            this.mask = tableSize - 1;
            this.tableStart = tableStart;
            this.entriesStart = tableStart + 4 * tableSize;
            this.namesStart = entriesStart + ENTRY_BYTES * count;
            this.namesLength = namesLength;
            this.dataStart = namesStart + namesLength;
            this.dataLength = dataLength;
        }

        /** Maps the file and checks that its parts add up to its length. */
        static Pack open(Path file) throws IOException {
            ByteBuffer map;
            try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
                check(channel.size() <= Integer.MAX_VALUE, "too big to map");
                // The mapping outlives the channel, which is all the cache needs
                map = channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size());
            }
            if (map.getInt() != MAGIC || map.getInt() != FORMAT) {
                throw new IOException("Not a Quench transform cache, or an older format");
            }
            int sourceCount = map.getInt();
            check(sourceCount >= 0 && sourceCount <= map.remaining() / Integer.BYTES, "source count");
            URL[] sources = new URL[sourceCount];
            for (int i = 0; i < sourceCount; i++) {
                int length = map.getInt();
                check(length >= 0 && length <= map.remaining(), "source");
                byte[] url = new byte[length];
                map.get(url);
                sources[i] = URI.create(new String(url, StandardCharsets.UTF_8)).toURL();
            }
            int count = map.getInt();
            int tableSize = map.getInt();
            int namesLength = map.getInt();
            int dataLength = map.getInt();
            check(count >= 0 && tableSize > count && Integer.bitCount(tableSize) == 1 && namesLength >= 0 && dataLength >= 0, "sizes");
            int tableStart = map.position();
            long end = tableStart + 4L * tableSize + (long) ENTRY_BYTES * count + namesLength + dataLength;
            check(end == map.capacity(), "length");
            return new Pack(map, sources, count, tableSize, tableStart, namesLength, dataLength);
        }

        /** Whether an entry's name and bytes lie inside the file and its kind and source make sense. */
        private boolean valid(int entry) {
            int nameOffset = map.getInt(entry + 4);
            int nameLength = map.getInt(entry + 8);
            int kind = map.getInt(entry + 12);
            int source = map.getInt(entry + 16);
            int dataOffset = map.getInt(entry + 20);
            int length = map.getInt(entry + 24);
            return nameOffset >= 0 && nameLength >= 0 && (long) nameOffset + nameLength <= namesLength
                    && (kind == ELSEWHERE ? source == -1 : (kind == AS_FOUND || kind == PATCHED) && source >= 0 && source < sources.length)
                    && dataOffset >= 0 && length >= 0 && (long) dataOffset + length <= dataLength;
        }

        private static void check(boolean ok, String what) throws IOException {
            if (!ok) {
                throw new IOException("Transform cache file is damaged: " + what);
            }
        }

        int size() {
            return count;
        }

        Entry get(String name) {
            int hash = name.hashCode();
            int slot = spread(hash) & mask;
            // Bounded, so even a damaged table with no free slot can't loop forever
            for (int probes = 0; probes <= mask; probes++, slot = (slot + 1) & mask) {
                int index = map.getInt(tableStart + 4 * slot) - 1;
                if (index < 0 || index >= count) {
                    return null;
                }
                int entry = entriesStart + index * ENTRY_BYTES;
                if (map.getInt(entry) == hash && valid(entry) && nameIs(entry, name)) {
                    return entryAt(entry);
                }
            }
            return null;
        }

        /** Every undamaged entry, with its name, for writing them into the next file. */
        void forEach(BiConsumer<String, Entry> action) {
            for (int i = 0; i < count; i++) {
                int entry = entriesStart + i * ENTRY_BYTES;
                if (!valid(entry)) {
                    continue;
                }
                byte[] name = new byte[map.getInt(entry + 8)];
                map.get(namesStart + map.getInt(entry + 4), name);
                action.accept(new String(name, StandardCharsets.UTF_8), entryAt(entry));
            }
        }

        private boolean nameIs(int entry, String name) {
            int offset = namesStart + map.getInt(entry + 4);
            int length = map.getInt(entry + 8);
            int chars = name.length();
            if (length == chars) {
                int i = 0;
                for (; i < chars; i++) {
                    char c = name.charAt(i);
                    if (c >= 0x80) {
                        break;
                    }
                    if (map.get(offset + i) != (byte) c) {
                        return false;
                    }
                }
                if (i == chars) {
                    return true;
                }
            }
            // A name with characters beyond ASCII: compare its UTF-8 bytes
            byte[] utf8 = name.getBytes(StandardCharsets.UTF_8);
            return utf8.length == length && map.slice(offset, length).equals(ByteBuffer.wrap(utf8));
        }

        private Entry entryAt(int entry) {
            int kind = map.getInt(entry + 12);
            if (kind == ELSEWHERE) {
                return ELSEWHERE_ENTRY;
            }
            ByteBuffer bytes = map.slice(dataStart + map.getInt(entry + 20), map.getInt(entry + 24));
            return new Stored(bytes, sources[map.getInt(entry + 16)], kind == PATCHED);
        }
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
