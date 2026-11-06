package sh.pustka.quench.launch.mod;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Quench's mod discovery index: for each jar in the mods folder, its size and modification time
 * when it was last read, and the {@code quench.mod.json} it held then, or that it had none. A jar
 * whose size and modification time still match isn't opened again; its metadata comes from here.
 *
 * <p>Only the metadata's text is kept, and it's parsed again each launch, which takes
 * microseconds, so a jar's problems are reported the same way whether it was read or not. The
 * index is a cache: one that's missing, broken or of another version is just rebuilt.
 *
 * <p>This runs first thing in a launch, when hardly anything is loaded yet, so it keeps to what's
 * cheap to load. It writes with a bare {@link JsonWriter}: setting up a {@code Gson} takes about
 * 14 ms there, several times what reading a jar costs.
 */
final class ModIndex {
    static final int VERSION = 1;
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");

    /**
     * What a jar held when it was last read.
     *
     * @param metadata its {@code quench.mod.json}, or null if it had none
     */
    record Entry(long size, long modified, String metadata) {
    }

    /** Jars by file name. */
    private final Map<String, Entry> entries;
    private boolean changed;

    private ModIndex(Map<String, Entry> entries, boolean changed) {
        this.entries = entries;
        this.changed = changed;
    }

    static ModIndex empty() {
        return new ModIndex(new TreeMap<>(), false);
    }

    /** The index in a file, or an empty one to rebuild if there's none or it can't be used. */
    static ModIndex load(Path file) {
        if (!Files.isRegularFile(file)) {
            return new ModIndex(new TreeMap<>(), true);
        }
        try {
            JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            if (root.get("version").getAsInt() != VERSION) {
                return new ModIndex(new TreeMap<>(), true);
            }
            Map<String, Entry> entries = new TreeMap<>();
            for (Map.Entry<String, JsonElement> jar : root.getAsJsonObject("jars").entrySet()) {
                JsonObject entry = jar.getValue().getAsJsonObject();
                JsonElement metadata = entry.get("metadata");
                entries.put(jar.getKey(), new Entry(entry.get("size").getAsLong(), entry.get("modified").getAsLong(),
                        metadata == null || metadata.isJsonNull() ? null : metadata.getAsString()));
            }
            return new ModIndex(entries, false);
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Quench's mod index {} can't be used, so every mod jar is read again", file, e);
            return new ModIndex(new TreeMap<>(), true);
        }
    }

    /** What the index knows of a jar, if the jar's size and modification time still match. */
    Entry find(String name, long size, long modified) {
        Entry entry = entries.get(name);
        return entry != null && entry.size() == size && entry.modified() == modified ? entry : null;
    }

    /** Records a jar the index didn't know, or knew with another size or modification time. */
    void put(String name, Entry entry) {
        entries.put(name, entry);
        changed = true;
    }

    /** Forgets jars that are gone from the mods folder. */
    void keepOnly(Set<String> names) {
        if (entries.keySet().retainAll(names)) {
            changed = true;
        }
    }

    /** Writes the index if anything changed, to a new file moved into place in one step. */
    void saveIfChanged(Path file) throws IOException {
        if (!changed) {
            return;
        }
        Files.createDirectories(file.getParent());
        // Named by the clock rather than by Files.createTempFile, whose random names start
        // SecureRandom, which takes tens of milliseconds at launch
        Path temp = file.resolveSibling(file.getFileName() + "." + Long.toHexString(System.nanoTime()) + ".tmp");
        try {
            try (JsonWriter json = new JsonWriter(Files.newBufferedWriter(temp, StandardCharsets.UTF_8))) {
                json.setIndent("  ");
                json.beginObject().name("version").value(VERSION).name("jars").beginObject();
                for (Map.Entry<String, Entry> jar : entries.entrySet()) {
                    Entry entry = jar.getValue();
                    json.name(jar.getKey()).beginObject()
                            .name("size").value(entry.size())
                            .name("modified").value(entry.modified())
                            .name("metadata").value(entry.metadata())
                            .endObject();
                }
                json.endObject().endObject();
            }
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
        changed = false;
    }
}
