package sh.pustka.quench.impl.join;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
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

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Builds a server's manifest from its loaded mods: each mod that runs on clients too, with its
 * jar's hash and a source. A mod's source is a URL from the owner's
 * {@code config/quench/sources.json}, or else Modrinth, which is asked in one request which
 * project and version each hash belongs to.
 *
 * <p>Modrinth's answers are kept in {@code .quench/cache/modrinth.json}: a hash it knows stays
 * known, and one it doesn't is asked about again after a day. The {@code .sha512} next to each
 * URL is checked once against the jar, so a stale URL shows in the server's log rather than
 * when a player joins.
 */
final class ServerManifest {
    /** How long a hash Modrinth didn't know is left before asking again. */
    static final long RECHECK_MISSING_MS = 24L * 60 * 60 * 1000;

    private ServerManifest() {
    }

    /** A loaded mod as the builder needs it. */
    record ServerMod(String id, String name, String version, String environment, List<Path> paths) {
    }

    /**
     * @param warnings for the owner: sources that don't work, mods players can't download
     * @param summary  one line for the log saying what players get
     */
    record Result(Manifest manifest, List<String> warnings, String summary) {
    }

    /**
     * @param network false to ask nothing of Modrinth or the owner's hosts, and use only what's
     *                cached from earlier starts
     */
    static Result build(List<ServerMod> loaded, Path gameDirectory, String minecraft, String quench, boolean network) {
        List<String> warnings = new ArrayList<>();
        Path sourcesFile = gameDirectory.resolve("config").resolve("quench").resolve(ServerSources.FILE);
        ServerSources sources = ServerSources.load(sourcesFile, warnings);
        Path cacheFile = gameDirectory.resolve(".quench").resolve("cache").resolve("modrinth.json");
        Cache cache = Cache.load(cacheFile);

        // The jars and their hashes, in load order
        List<ServerMod> clientMods = new ArrayList<>();
        Map<String, String> hashes = new LinkedHashMap<>();
        Map<String, Long> sizes = new LinkedHashMap<>();
        for (ServerMod mod : loaded) {
            if (!mod.environment().equals("*")) {
                continue;
            }
            clientMods.add(mod);
            Path jar = mod.paths().size() == 1 && Files.isRegularFile(mod.paths().getFirst()) ? mod.paths().getFirst() : null;
            if (jar == null) {
                continue;
            }
            try {
                hashes.put(mod.id(), Hashes.sha512(jar));
                sizes.put(mod.id(), Files.size(jar));
            } catch (IOException e) {
                warnings.add(mod.name() + "'s jar " + jar + " can't be read, so players can't download it: " + e.getMessage());
            }
        }
        for (String id : sources.urls().keySet()) {
            if (clientMods.stream().noneMatch(mod -> mod.id().equals(id))) {
                warnings.add(sourcesFile + " has a URL for " + id + ", but no mod by that id that runs on clients is loaded");
            }
        }

        // Modrinth, for the jars with no URL of the owner's
        Map<String, Manifest.Modrinth> onModrinth = new LinkedHashMap<>();
        if (sources.modrinth()) {
            long now = System.currentTimeMillis();
            Set<String> ask = new HashSet<>();
            for (Map.Entry<String, String> entry : hashes.entrySet()) {
                String hash = entry.getValue();
                if (sources.urls().containsKey(entry.getKey()) || cache.found.containsKey(hash)) {
                    continue;
                }
                Long missingSince = cache.missing.get(hash);
                if (missingSince == null || now - missingSince > RECHECK_MISSING_MS) {
                    ask.add(hash);
                }
            }
            if (!ask.isEmpty() && network) {
                try {
                    Map<String, Manifest.Modrinth> answers = Modrinth.lookUp(ask);
                    for (String hash : ask) {
                        Manifest.Modrinth found = answers.get(hash);
                        if (found != null) {
                            cache.found.put(hash, found);
                            cache.missing.remove(hash);
                        } else {
                            cache.missing.put(hash, now);
                        }
                    }
                } catch (IOException e) {
                    warnings.add("Couldn't look this server's mods up on Modrinth, so players can only download the ones it already knew"
                            + " or that " + sourcesFile + " names: " + e.getMessage());
                }
            }
            for (Map.Entry<String, String> entry : hashes.entrySet()) {
                Manifest.Modrinth found = cache.found.get(entry.getValue());
                if (found != null && !sources.urls().containsKey(entry.getKey())) {
                    onModrinth.put(entry.getKey(), found);
                }
            }
        }

        // The owner's URLs, each checked once against the .sha512 next to it
        for (Map.Entry<String, String> entry : sources.urls().entrySet()) {
            String hash = hashes.get(entry.getKey());
            String url = entry.getValue();
            if (hash == null || hash.equals(cache.checked.get(url)) || !network) {
                continue;
            }
            try {
                String published = Downloads.publishedSha512(url);
                if (published.equals(hash)) {
                    cache.checked.put(url, hash);
                } else {
                    warnings.add("The " + url + ".sha512 that " + sourcesFile + " points " + entry.getKey()
                            + " at doesn't match the jar in mods/, so players' downloads of it will stop: update the URL");
                }
            } catch (IOException e) {
                warnings.add("Couldn't check " + url + ".sha512 for " + entry.getKey() + "; players' downloads need it: " + e.getMessage());
            }
        }
        if (network) {
            cache.saveQuietly(cacheFile);
        }

        List<Manifest.Mod> mods = new ArrayList<>();
        Set<String> fileNames = new HashSet<>();
        int fromModrinth = 0;
        Map<String, Integer> fromHosts = new TreeMap<>();
        for (ServerMod mod : clientMods) {
            String hash = hashes.get(mod.id());
            if (hash == null) {
                if (mod.paths().size() != 1 || !Files.isRegularFile(mod.paths().getFirst())) {
                    // The mod being developed, run from its folders
                    mods.add(new Manifest.Mod(mod.id(), mod.name(), mod.version(), null, 0, null, null));
                }
                continue;
            }
            String file = fileName(mod.paths().getFirst().getFileName().toString(), hash, fileNames);
            Manifest.Source source;
            if (sources.urls().containsKey(mod.id())) {
                Manifest.Url url = new Manifest.Url(sources.urls().get(mod.id()));
                source = url;
                fromHosts.merge(url.host(), 1, Integer::sum);
            } else if (onModrinth.containsKey(mod.id())) {
                source = onModrinth.get(mod.id());
                fromModrinth++;
            } else {
                source = null;
                warnings.add(mod.name() + " " + mod.version() + " has nowhere for players to download it: "
                        + (sources.modrinth() ? "Modrinth doesn't have this jar, and " : "") + sourcesFile + " names no URL for it");
            }
            mods.add(new Manifest.Mod(mod.id(), mod.name(), mod.version(), file, sizes.get(mod.id()), hash, source));
        }
        Manifest manifest = new Manifest(minecraft, quench, mods);
        return new Result(manifest, warnings, summary(manifest, fromModrinth, fromHosts));
    }

    /** "Players get 3 mods from this server's list (2.1 MB): 1 from Modrinth, 2 from maven.pustka.sh". */
    private static String summary(Manifest manifest, int fromModrinth, Map<String, Integer> fromHosts) {
        int count = manifest.mods().size();
        if (count == 0) {
            return "No mods run on both sides, so any player can join, as on a vanilla server";
        }
        StringBuilder line = new StringBuilder("Players who join need " + count + (count == 1 ? " mod" : " mods")
                + " from this server (" + Sizes.format(manifest.totalSize()) + ")");
        List<String> parts = new ArrayList<>();
        if (fromModrinth > 0) {
            parts.add(fromModrinth + " from Modrinth");
        }
        fromHosts.forEach((host, n) -> parts.add(n + " from " + host));
        long none = manifest.mods().stream().filter(mod -> !mod.fromFolders() && mod.source() == null).count();
        if (none > 0) {
            parts.add(none + " with no download");
        }
        long folders = manifest.mods().stream().filter(Manifest.Mod::fromFolders).count();
        if (folders > 0) {
            parts.add(folders + " in development");
        }
        if (!parts.isEmpty()) {
            line.append(": ").append(String.join(", ", parts));
        }
        return line.toString();
    }

    /** The jar's name as a client may use it: a plain file name ending in .jar, unique in the list. */
    static String fileName(String name, String sha512, Set<String> taken) {
        String base = name.regionMatches(true, name.length() - 4, ".jar", 0, 4) ? name.substring(0, name.length() - 4) : name;
        base = base.replaceAll("[^A-Za-z0-9._+-]", "_");
        if (base.isEmpty() || !Character.isLetterOrDigit(base.charAt(0))) {
            base = "mod" + base;
        }
        if (base.length() > 120) {
            base = base.substring(0, 120);
        }
        String file = base + ".jar";
        if (!taken.add(file.toLowerCase(Locale.ROOT))) {
            file = base + "-" + sha512.substring(0, 8) + ".jar";
            taken.add(file.toLowerCase(Locale.ROOT));
        }
        return file;
    }

    /** What Modrinth said about each hash, and which URLs' checksums matched. */
    private static final class Cache {
        final Map<String, Manifest.Modrinth> found = new TreeMap<>();
        final Map<String, Long> missing = new TreeMap<>();
        final Map<String, String> checked = new TreeMap<>();
        private String loadedJson = "";

        /** The cache as saved, or an empty one if there's none or it can't be read: everything is then asked again. */
        static Cache load(Path file) {
            String json;
            try {
                json = Files.readString(file);
            } catch (IOException e) {
                return new Cache();
            }
            Cache cache = new Cache();
            try {
                JsonObject root = JsonParser.parseString(json).getAsJsonObject();
                if (root.has("found")) {
                    for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("found").entrySet()) {
                        JsonObject value = entry.getValue().getAsJsonObject();
                        cache.found.put(entry.getKey(), new Manifest.Modrinth(value.get("project").getAsString(), value.get("version").getAsString()));
                    }
                }
                if (root.has("missing")) {
                    for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("missing").entrySet()) {
                        cache.missing.put(entry.getKey(), entry.getValue().getAsLong());
                    }
                }
                if (root.has("checked")) {
                    for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("checked").entrySet()) {
                        cache.checked.put(entry.getKey(), entry.getValue().getAsString());
                    }
                }
                cache.loadedJson = cache.toJson();
                return cache;
            } catch (RuntimeException e) {
                return new Cache();
            }
        }

        String toJson() {
            JsonObject root = new JsonObject();
            root.addProperty("format", 1);
            JsonObject foundObject = new JsonObject();
            found.forEach((hash, modrinth) -> {
                JsonObject value = new JsonObject();
                value.addProperty("project", modrinth.project());
                value.addProperty("version", modrinth.version());
                foundObject.add(hash, value);
            });
            root.add("found", foundObject);
            JsonObject missingObject = new JsonObject();
            missing.forEach(missingObject::addProperty);
            root.add("missing", missingObject);
            JsonObject checkedObject = new JsonObject();
            checked.forEach(checkedObject::addProperty);
            root.add("checked", checkedObject);
            return root.toString();
        }

        void saveQuietly(Path file) {
            String json = toJson();
            if (json.equals(loadedJson)) {
                return;
            }
            try {
                Files.createDirectories(file.getParent());
                Path temp = file.resolveSibling(file.getFileName() + ".tmp");
                Files.writeString(temp, json, StandardCharsets.UTF_8);
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                // Asked again next start
            }
        }
    }
}
