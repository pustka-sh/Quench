package sh.pustka.quench.impl.join;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import sh.pustka.quench.api.Quench;
import sh.pustka.quench.launch.mod.ModCandidate;
import sh.pustka.quench.launch.mod.ModDiscovery;
import sh.pustka.quench.launch.mod.ModLoadingException;
import sh.pustka.quench.launch.mod.ModResolver;
import sh.pustka.quench.launch.mod.Version;

/**
 * A server's profile: its folder in {@code quench/servers}, whose {@code mods} folder the game
 * loads when it runs for that server, and {@code profile.json}, which records the files Quench
 * put there. Files the player adds themselves are left alone, so a profile can hold a client-only
 * mod such as a minimap too.
 */
final class ServerProfile {
    static final String FILE = "profile.json";
    private static final Set<String> WINDOWS_RESERVED = Set.of("con", "prn", "aux", "nul",
            "com1", "com2", "com3", "com4", "com5", "com6", "com7", "com8", "com9",
            "lpt1", "lpt2", "lpt3", "lpt4", "lpt5", "lpt6", "lpt7", "lpt8", "lpt9");

    final String key;
    final Path folder;

    private ServerProfile(String key, Path folder) {
        this.key = key;
        this.folder = folder;
    }

    /** The profile for a server's address, as the player typed it in the server list. */
    static ServerProfile of(Path gameDirectory, String address) {
        String key = key(address);
        return new ServerProfile(key, gameDirectory.resolve("quench").resolve("servers").resolve(key));
    }

    /**
     * The folder name for an address: lowercase letters, digits, dots, dashes and underscores,
     * which the launch code accepts as {@code quench.profile}, and Windows as a folder name.
     */
    static String key(String address) {
        String lower = address.trim().toLowerCase(Locale.ROOT);
        String key = lower.replaceAll("[^a-z0-9._-]", "_").replace("..", "__");
        while (key.endsWith(".")) {
            key = key.substring(0, key.length() - 1) + "_";
        }
        if (key.isEmpty() || !Character.isLetterOrDigit(key.charAt(0))) {
            key = "server" + key;
        }
        int dot = key.indexOf('.');
        if (WINDOWS_RESERVED.contains(dot < 0 ? key : key.substring(0, dot))) {
            key = "server-" + key;
        }
        if (key.length() > 64) {
            key = key.substring(0, 47) + "-" + Hashes.fingerprint(lower.getBytes(StandardCharsets.UTF_8)).substring(0, 16);
        }
        return key;
    }

    Path mods() {
        return folder.resolve("mods");
    }

    /**
     * What joining with a manifest takes.
     *
     * @param download    mods to download, each with the file it goes to
     * @param present     mods whose files are in the folder already, by id
     * @param unavailable mods that can't be downloaded: no source, or run from folders on the server
     */
    record Plan(Map<Manifest.Mod, Path> download, Map<String, Path> present, List<Manifest.Mod> unavailable) {
        long downloadSize() {
            return download.keySet().stream().mapToLong(Manifest.Mod::size).sum();
        }
    }

    Plan plan(Manifest manifest) throws IOException {
        Map<String, Path> byHash = jarsByHash();
        Map<String, String> ours = recordedFiles();
        Map<Manifest.Mod, Path> download = new LinkedHashMap<>();
        Map<String, Path> present = new LinkedHashMap<>();
        List<Manifest.Mod> unavailable = new ArrayList<>();
        Set<String> targets = new HashSet<>();
        for (Manifest.Mod mod : manifest.mods()) {
            if (mod.fromFolders()) {
                unavailable.add(mod);
            } else if (byHash.containsKey(mod.sha512())) {
                present.put(mod.id(), byHash.get(mod.sha512()));
            } else if (mod.source() == null) {
                unavailable.add(mod);
            } else {
                Path target = mods().resolve(mod.file());
                // A file of the player's own by that name stays; Quench's own from an earlier visit is replaced
                if ((Files.exists(target) && !ours.containsKey(mod.file())) || !targets.add(target.getFileName().toString().toLowerCase(Locale.ROOT))) {
                    String base = mod.file().substring(0, mod.file().length() - 4);
                    target = mods().resolve(base + "-" + mod.sha512().substring(0, 8) + ".jar");
                    targets.add(target.getFileName().toString().toLowerCase(Locale.ROOT));
                }
                download.put(mod, target);
            }
        }
        return new Plan(download, present, unavailable);
    }

    /**
     * Once every download is in: files Quench put there for an earlier visit that the server no
     * longer lists are removed, unless the player changed them, and the new list is recorded.
     */
    void finish(Manifest manifest, String fingerprint, String address, String name) throws IOException {
        Map<String, Path> byHash = jarsByHash();
        Map<String, String> files = new TreeMap<>();
        for (Manifest.Mod mod : manifest.mods()) {
            Path file = mod.fromFolders() ? null : byHash.get(mod.sha512());
            if (file != null) {
                files.put(file.getFileName().toString(), mod.sha512());
            }
        }
        for (Map.Entry<String, String> old : recordedFiles().entrySet()) {
            if (files.containsKey(old.getKey())) {
                continue;
            }
            Path file = mods().resolve(old.getKey());
            if (Files.isRegularFile(file) && old.getValue().equals(Hashes.sha512(file))) {
                Files.delete(file);
            }
        }

        JsonObject root = new JsonObject();
        root.addProperty("format", 1);
        root.addProperty("address", address);
        root.addProperty("name", name);
        root.addProperty("manifest", fingerprint);
        JsonObject recorded = new JsonObject();
        files.forEach(recorded::addProperty);
        root.add("files", recorded);
        Files.createDirectories(folder);
        Path temp = folder.resolve(FILE + ".tmp");
        Files.writeString(temp, new GsonBuilder().setPrettyPrinting().create().toJson(root) + "\n", StandardCharsets.UTF_8);
        Files.move(temp, folder.resolve(FILE), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /**
     * Why the game couldn't start with this profile's mods, or an empty list if it could: the
     * same checks the launch makes, plus mods for both sides the server doesn't run, which would
     * stop the join again after the restart.
     */
    List<String> check(Manifest manifest) {
        List<ModCandidate> found;
        try {
            found = ModDiscovery.discover(folder, null);
        } catch (ModLoadingException e) {
            return e.problems();
        }
        List<ModCandidate> resolved;
        try {
            resolved = ModResolver.resolve(found, builtIns(), "client");
        } catch (ModLoadingException e) {
            return e.problems();
        }
        List<String> problems = new ArrayList<>();
        for (ModCandidate mod : resolved) {
            if (mod.metadata().environment().equals("*") && manifest.mod(mod.metadata().id()) == null) {
                problems.add(mod.metadata().name() + " in " + mods() + " runs on both sides, but the server doesn't have it: take it out of that folder");
            }
        }
        return problems;
    }

    /** What the launch code checks mods' dependencies against: this game's Minecraft, Quench, API and Java. */
    private static List<ModResolver.BuiltIn> builtIns() {
        // As the launch code makes them; a version it can't read is null, which the resolver reports
        return List.of(
                new ModResolver.BuiltIn("minecraft", "Minecraft", Version.parse(System.getProperty("quench.minecraftVersion", ""))),
                new ModResolver.BuiltIn("quench", "Quench", Version.parse(System.getProperty("quench.version", "dev"))),
                new ModResolver.BuiltIn("quench-api", "Quench's API", Version.parse(Quench.API_VERSION)),
                new ModResolver.BuiltIn("java", "Java", Version.parse(String.valueOf(Runtime.version().feature()))));
    }

    /** The jars in the mods folder, by their SHA-512. */
    private Map<String, Path> jarsByHash() throws IOException {
        Map<String, Path> jars = new LinkedHashMap<>();
        if (!Files.isDirectory(mods())) {
            return jars;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(mods(), "*.jar")) {
            for (Path jar : stream) {
                if (Files.isRegularFile(jar)) {
                    jars.putIfAbsent(Hashes.sha512(jar), jar);
                }
            }
        }
        return jars;
    }

    /** The fingerprint of the manifest the profile was last made for, or null if there's none. */
    String recordedFingerprint() {
        try {
            JsonElement value = JsonParser.parseString(Files.readString(folder.resolve(FILE))).getAsJsonObject().get("manifest");
            return value != null && value.isJsonPrimitive() ? value.getAsString() : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** The files profile.json says Quench put in the mods folder, with their SHA-512s. */
    private Map<String, String> recordedFiles() {
        Map<String, String> files = new TreeMap<>();
        try {
            JsonObject root = JsonParser.parseString(Files.readString(folder.resolve(FILE))).getAsJsonObject();
            JsonElement recorded = root.get("files");
            if (recorded != null && recorded.isJsonObject()) {
                for (Map.Entry<String, JsonElement> entry : recorded.getAsJsonObject().entrySet()) {
                    // Only plain names in the mods folder, whatever the file says
                    if (entry.getValue().isJsonPrimitive() && !entry.getKey().contains("/") && !entry.getKey().contains("\\")
                            && !entry.getKey().startsWith(".")) {
                        files.put(entry.getKey(), entry.getValue().getAsString());
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            // No profile yet, or an unreadable one: no file counts as Quench's
        }
        return files;
    }
}
