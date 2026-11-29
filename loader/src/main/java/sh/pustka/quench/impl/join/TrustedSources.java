package sh.pustka.quench.impl.join;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * The hosts besides Modrinth a player has trusted to download mods from, kept in
 * {@code quench/trusted-sources.json}. A host is added only when the player ticks it on the
 * join screen, and the player can take it out of the file again.
 */
public final class TrustedSources {
    static final String FILE = "trusted-sources.json";
    private final Path file;
    private final Set<String> hosts;

    private TrustedSources(Path file, Set<String> hosts) {
        this.file = file;
        this.hosts = hosts;
    }

    /** The player's list, or an empty one if there's none yet or it can't be read. */
    public static TrustedSources load(Path file) {
        Set<String> hosts = new TreeSet<>();
        try {
            JsonElement root = JsonParser.parseString(Files.readString(file));
            JsonElement list = root.isJsonObject() ? root.getAsJsonObject().get("hosts") : null;
            if (list != null && list.isJsonArray()) {
                for (JsonElement host : list.getAsJsonArray()) {
                    if (host.isJsonPrimitive() && host.getAsJsonPrimitive().isString()) {
                        hosts.add(host.getAsString().toLowerCase(Locale.ROOT));
                    }
                }
            }
        } catch (NoSuchFileException e) {
            // Nothing trusted yet
        } catch (IOException | RuntimeException e) {
            // Unreadable: trust nothing until the player ticks a host again
        }
        return new TrustedSources(file, hosts);
    }

    public synchronized boolean trusts(String host) {
        return hosts.contains(host.toLowerCase(Locale.ROOT));
    }

    /** Adds the host and saves the list. */
    public synchronized void trust(String host) throws IOException {
        if (!hosts.add(host.toLowerCase(Locale.ROOT))) {
            return;
        }
        JsonObject root = new JsonObject();
        JsonArray list = new JsonArray();
        hosts.forEach(list::add);
        root.add("hosts", list);
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temp, new GsonBuilder().setPrettyPrinting().create().toJson(root) + "\n", StandardCharsets.UTF_8);
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
