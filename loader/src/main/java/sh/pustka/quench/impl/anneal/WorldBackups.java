package sh.pustka.quench.impl.anneal;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.ToLongFunction;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Backs a world up before it opens with a different mod list than last time. The list from the
 * last open lives in {@code quench/mods.json} inside the world folder; a world that was never
 * opened through Quench counts as having had no mods. Each world keeps its newest few backups,
 * and a backup never takes the disk below {@link #FREE_SPACE_FLOOR}.
 */
final class WorldBackups {
    private static final Logger LOGGER = LoggerFactory.getLogger("Anneal");
    static final String SUFFIX = "_before-mod-change.zip";
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    /** Anneal's backups kept per world; Minecraft's own "Make Backup" zips are never touched. */
    static final int KEEP = 5;
    /** Free disk space a backup must leave behind. */
    static final long FREE_SPACE_FLOOR = 256L << 20;

    /** Files every world has before it first loads, which hold none of its game. */
    private static final Set<String> SETTINGS_FILES = Set.of("level.dat", "level.dat_old", "session.lock");

    /**
     * A world about to open.
     *
     * @param backups the folder its backups go in
     */
    record World(Path folder, String id, Path backups) {
    }

    /**
     * The world's mods changed since it was last opened.
     *
     * @param description what changed, such as "2 mods added, 1 removed"
     * @param backup the backup made first, or null if there is none
     * @param problem why there is no backup, or null if there is one
     */
    record Change(String description, Path backup, String problem) {
    }

    private WorldBackups() {
    }

    /**
     * Compares the mod list with the last open, backs the world up if it changed, and records
     * the new list.
     *
     * @param mods mod ids and versions
     * @param freeSpace usable bytes on the disk holding a folder
     * @return what changed, or null if nothing did
     */
    static Change check(World world, Map<String, String> mods, LocalDateTime now, ToLongFunction<Path> freeSpace) {
        Path record = world.folder().resolve("quench").resolve("mods.json");
        Map<String, String> current = new TreeMap<>(mods);
        Change change = null;
        if (hasGameSaved(world.folder())) {
            Map<String, String> previous = read(record);
            if (!previous.equals(current)) {
                change = backUp(world, describe(previous, current), now, freeSpace);
            }
        }
        write(record, current);
        return change;
    }

    /**
     * Whether the world holds more than its settings. Minecraft writes level.dat before a new world
     * first loads, so one created a moment ago has nothing else, and nothing to back up.
     */
    private static boolean hasGameSaved(Path folder) {
        try (Stream<Path> files = Files.walk(folder)) {
            return files.filter(Files::isRegularFile).map(folder::relativize)
                    .anyMatch(file -> !SETTINGS_FILES.contains(file.toString()) && !file.startsWith("quench"));
        } catch (IOException | UncheckedIOException e) {
            return true; // Can't tell, so back it up
        }
    }

    /** "2 mods added, 1 removed, 1 updated". */
    static String describe(Map<String, String> before, Map<String, String> after) {
        int added = 0;
        int removed = 0;
        int updated = 0;
        for (Map.Entry<String, String> mod : after.entrySet()) {
            String old = before.get(mod.getKey());
            if (old == null) {
                added++;
            } else if (!old.equals(mod.getValue())) {
                updated++;
            }
        }
        for (String id : before.keySet()) {
            if (!after.containsKey(id)) {
                removed++;
            }
        }
        List<String> parts = new ArrayList<>();
        if (added > 0) {
            parts.add(added + (added == 1 ? " mod added" : " mods added"));
        }
        if (removed > 0) {
            parts.add(removed + (parts.isEmpty() ? (removed == 1 ? " mod removed" : " mods removed") : " removed"));
        }
        if (updated > 0) {
            parts.add(updated + (parts.isEmpty() ? (updated == 1 ? " mod updated" : " mods updated") : " updated"));
        }
        return String.join(", ", parts);
    }

    static long usableSpace(Path folder) {
        try {
            return Files.getFileStore(folder).getUsableSpace();
        } catch (IOException e) {
            return Long.MAX_VALUE; // Unknown; try the backup anyway
        }
    }

    private static Change backUp(World world, String changes, LocalDateTime now, ToLongFunction<Path> freeSpace) {
        LOGGER.info("World \"{}\" was last opened with different mods ({}); backing it up first", world.id(), changes);
        Path zip = world.backups().resolve(world.id() + "_" + now.format(TIMESTAMP) + SUFFIX);
        try {
            Files.createDirectories(world.backups());
            List<Path> older = backupsOf(world.backups(), world.id());
            long needed = sizeOf(world.folder()) + FREE_SPACE_FLOOR;
            if (!makeRoom(older, needed, freeSpace.applyAsLong(world.backups()))) {
                LOGGER.warn("There isn't enough disk space to back up world \"{}\"; opening it anyway", world.id());
                return new Change(changes, null, "there isn't enough disk space");
            }
            long start = System.nanoTime();
            zip(world, zip);
            LOGGER.info("Backed up to {} ({} MB, {} s)", zip, String.format("%.1f", Files.size(zip) / 1e6),
                    String.format("%.1f", (System.nanoTime() - start) / 1e9));
            older.add(zip);
            for (Path old : older.subList(0, Math.max(0, older.size() - KEEP))) {
                Files.deleteIfExists(old);
            }
            return new Change(changes, zip, null);
        } catch (IOException | UncheckedIOException e) {
            LOGGER.error("Backing up world \"{}\" failed; opening it anyway", world.id(), e);
            try {
                Files.deleteIfExists(zip);
            } catch (IOException ignored) {
                // Leave the partial zip; its name says what it was
            }
            return new Change(changes, null, "backing it up failed");
        }
    }

    /** This world's Anneal backups, oldest first. */
    private static List<Path> backupsOf(Path folder, String worldId) throws IOException {
        // Exact names only, so world "a" never claims the backups of world "a_b"
        Pattern name = Pattern.compile(Pattern.quote(worldId) + "_\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}" + Pattern.quote(SUFFIX));
        List<Path> backups = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(folder)) {
            for (Path file : files) {
                if (name.matcher(file.getFileName().toString()).matches() && Files.isRegularFile(file)) {
                    backups.add(file);
                }
            }
        }
        // Names sort by their timestamp
        backups.sort(null);
        return backups;
    }

    /**
     * Deletes the oldest of the world's backups until the new one fits, but only if that frees
     * enough; otherwise deletes nothing.
     */
    private static boolean makeRoom(List<Path> older, long needed, long free) throws IOException {
        if (free >= needed) {
            return true;
        }
        long reclaimable = 0;
        for (Path old : older) {
            reclaimable += Files.size(old);
        }
        if (free + reclaimable < needed) {
            return false;
        }
        while (free < needed) {
            Path oldest = older.removeFirst();
            free += Files.size(oldest);
            Files.delete(oldest);
        }
        return true;
    }

    private static long sizeOf(Path folder) throws IOException {
        try (Stream<Path> files = Files.walk(folder)) {
            long size = 0;
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                size += Files.size(file);
            }
            return size;
        }
    }

    /** Zips the world folder, without its lock file, the way Minecraft's own backups are laid out. */
    private static void zip(World world, Path zip) throws IOException {
        try (OutputStream file = Files.newOutputStream(zip);
             ZipOutputStream out = new ZipOutputStream(file);
             Stream<Path> files = Files.walk(world.folder())) {
            for (Path path : files.filter(Files::isRegularFile).toList()) {
                if (path.getFileName().toString().equals("session.lock")) {
                    continue;
                }
                // Entries start with the world's folder name
                out.putNextEntry(new ZipEntry(world.id() + "/" + world.folder().relativize(path).toString().replace('\\', '/')));
                Files.copy(path, out);
                out.closeEntry();
            }
        }
    }

    private static Map<String, String> read(Path record) {
        Map<String, String> mods = new TreeMap<>();
        try {
            if (Files.isRegularFile(record)) {
                JsonObject json = JsonParser.parseString(Files.readString(record)).getAsJsonObject().getAsJsonObject("mods");
                json.entrySet().forEach(entry -> mods.put(entry.getKey(), entry.getValue().getAsString()));
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Couldn't read the mod list this world was last opened with, at {}", record, e);
        }
        return mods;
    }

    private static void write(Path record, Map<String, String> mods) {
        JsonObject json = new JsonObject();
        JsonObject list = new JsonObject();
        mods.forEach(list::addProperty);
        json.add("mods", list);
        try {
            Files.createDirectories(record.getParent());
            Files.writeString(record, new GsonBuilder().setPrettyPrinting().create().toJson(json));
        } catch (IOException e) {
            LOGGER.warn("Couldn't record this world's mod list at {}", record, e);
        }
    }
}
