package sh.pustka.quench.impl.join;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * What a player needs to join a server: each mod the server runs that runs on clients too, with
 * its file's SHA-512 and where to download it. The server sends it as JSON at the start of the
 * configuration phase, and a summary of it in the status response.
 *
 * <p>It comes from the server, so {@link #parse} checks everything a client acts on: ids, file
 * names, hashes, sizes and sources.
 *
 * @param minecraft the server's Minecraft version
 * @param quench    the server's Quench version
 */
public record Manifest(String minecraft, String quench, List<Mod> mods) {
    public static final int FORMAT = 1;
    /** Far more than any server runs, and few enough that a bad manifest can't make a client do much. */
    static final int MAX_MODS = 2_000;
    /** The largest file a manifest may list: 1 GiB. */
    static final long MAX_FILE_SIZE = 1L << 30;
    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_-]{1,63}");
    private static final Pattern SHA512 = Pattern.compile("[0-9a-f]{128}");
    private static final Pattern MODRINTH_ID = Pattern.compile("[A-Za-z0-9]{1,32}");
    /** A plain file name, without folders: where the file goes in the player's profile. */
    private static final Pattern FILE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._+-]{0,127}\\.jar");

    public Manifest {
        mods = List.copyOf(mods);
    }

    /**
     * One mod. A mod the server runs from folders, the one being developed, has no file, size,
     * hash or source: it can't be downloaded, only matched by id and version.
     *
     * @param file   the jar's name on the server, which the client uses too
     * @param sha512 the jar's SHA-512, in lowercase hex
     * @param source where to download it, or null if the server knows nowhere
     */
    public record Mod(String id, String name, String version, String file, long size, String sha512, Source source) {
        /** True for a mod in development, run from its folders: there's no file to download. */
        public boolean fromFolders() {
            return sha512 == null;
        }
    }

    /** Where a mod's file can be downloaded. */
    public sealed interface Source permits Modrinth, Url {
    }

    /** A version on Modrinth: its API gives the file's URL and Modrinth's own hashes. */
    public record Modrinth(String project, String version) implements Source {
    }

    /** A URL on another host, which the player must trust, with its SHA-512 published next to it. */
    public record Url(String url) implements Source {
        /** The host the player trusts or not, in lowercase. */
        public String host() {
            return URI.create(url).getHost().toLowerCase(Locale.ROOT);
        }
    }

    /** The mods' total size in bytes. */
    public long totalSize() {
        long total = 0;
        for (Mod mod : mods) {
            total += mod.size();
        }
        return total;
    }

    /** The mod with this id, or null. */
    public Mod mod(String id) {
        for (Mod mod : mods) {
            if (mod.id().equals(id)) {
                return mod;
            }
        }
        return null;
    }

    /** The manifest as the server sends it: compact JSON, its fields always in the same order. */
    public String toJson() {
        JsonObject root = new JsonObject();
        root.addProperty("format", FORMAT);
        root.addProperty("minecraft", minecraft);
        root.addProperty("quench", quench);
        JsonArray list = new JsonArray();
        for (Mod mod : mods) {
            JsonObject entry = new JsonObject();
            entry.addProperty("id", mod.id());
            entry.addProperty("name", mod.name());
            entry.addProperty("version", mod.version());
            if (!mod.fromFolders()) {
                entry.addProperty("file", mod.file());
                entry.addProperty("size", mod.size());
                entry.addProperty("sha512", mod.sha512());
            }
            switch (mod.source()) {
                case Modrinth modrinth -> {
                    JsonObject source = new JsonObject();
                    source.addProperty("project", modrinth.project());
                    source.addProperty("version", modrinth.version());
                    entry.add("modrinth", source);
                }
                case Url url -> entry.addProperty("url", url.url());
                case null -> {
                }
            }
            list.add(entry);
        }
        root.add("mods", list);
        return root.toString();
    }

    public byte[] toBytes() {
        return toJson().getBytes(StandardCharsets.UTF_8);
    }

    /** Reads and checks a server's manifest. */
    public static Manifest parse(String json) {
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                throw new IllegalArgumentException("The server's mod list isn't a JSON object");
            }
            root = parsed.getAsJsonObject();
        } catch (JsonParseException e) {
            throw new IllegalArgumentException("The server's mod list isn't valid JSON: " + e.getMessage(), e);
        }
        int format = integer(root, "format");
        if (format != FORMAT) {
            throw new IllegalArgumentException(format > FORMAT
                    ? "The server's mod list is format " + format + ", from a newer Quench; update Quench to join it"
                    : "The server's mod list has an unknown format " + format);
        }
        String minecraft = string(root, "minecraft");
        String quench = string(root, "quench");
        JsonElement modsElement = root.get("mods");
        if (modsElement == null || !modsElement.isJsonArray()) {
            throw new IllegalArgumentException("The server's mod list has no \"mods\" list");
        }
        JsonArray array = modsElement.getAsJsonArray();
        if (array.size() > MAX_MODS) {
            throw new IllegalArgumentException("The server lists " + array.size() + " mods, more than the " + MAX_MODS + " Quench accepts");
        }
        List<Mod> mods = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        Set<String> files = new HashSet<>();
        for (JsonElement element : array) {
            if (!element.isJsonObject()) {
                throw new IllegalArgumentException("The server's mod list holds something that isn't a mod");
            }
            Mod mod = mod(element.getAsJsonObject());
            if (!ids.add(mod.id())) {
                throw new IllegalArgumentException("The server lists " + mod.id() + " twice");
            }
            if (mod.file() != null && !files.add(mod.file().toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("The server lists the file " + mod.file() + " twice");
            }
            mods.add(mod);
        }
        return new Manifest(minecraft, quench, mods);
    }

    private static Mod mod(JsonObject entry) {
        String id = string(entry, "id");
        if (!ID.matcher(id).matches()) {
            throw new IllegalArgumentException("The server lists a mod id Quench doesn't accept: \"" + id + "\"");
        }
        String name = string(entry, "name");
        String version = string(entry, "version");
        if (!entry.has("sha512")) {
            // A mod in development, which the server runs from folders
            return new Mod(id, name, version, null, 0, null, null);
        }
        String file = string(entry, "file");
        if (!FILE.matcher(file).matches()) {
            throw new IllegalArgumentException("The server names " + id + "'s file \"" + file + "\", which isn't a plain .jar file name");
        }
        long size = number(entry, "size");
        if (size < 0 || size > MAX_FILE_SIZE) {
            throw new IllegalArgumentException("The server gives " + id + " a size of " + size + " bytes");
        }
        String sha512 = string(entry, "sha512");
        if (!SHA512.matcher(sha512).matches()) {
            throw new IllegalArgumentException("The server gives " + id + " a SHA-512 that isn't 128 lowercase hex digits");
        }
        Source source = null;
        if (entry.has("modrinth")) {
            JsonElement value = entry.get("modrinth");
            if (!value.isJsonObject()) {
                throw new IllegalArgumentException("The server's Modrinth source for " + id + " isn't an object");
            }
            String project = string(value.getAsJsonObject(), "project");
            String versionId = string(value.getAsJsonObject(), "version");
            if (!MODRINTH_ID.matcher(project).matches() || !MODRINTH_ID.matcher(versionId).matches()) {
                throw new IllegalArgumentException("The server gives " + id + " Modrinth ids Quench doesn't accept");
            }
            source = new Modrinth(project, versionId);
        } else if (entry.has("url")) {
            String url = string(entry, "url");
            String problem = urlProblem(url);
            if (problem != null) {
                throw new IllegalArgumentException("The server's download for " + id + " " + problem + ": " + url);
            }
            source = new Url(url);
        }
        return new Mod(id, name, version, file, size, sha512, source);
    }

    /**
     * Why a URL can't be a download source, or null if it can: it must be HTTPS, apart from the
     * player's own machine, and name a host.
     */
    static String urlProblem(String url) {
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            return "isn't a URL";
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (uri.getHost() == null || uri.getHost().isEmpty()) {
            return "names no host";
        }
        if (uri.getRawUserInfo() != null) {
            return "carries a user name or password";
        }
        if (scheme.equals("https")) {
            return null;
        }
        if (scheme.equals("http") && isLoopback(uri.getHost())) {
            return null;
        }
        return "isn't HTTPS";
    }

    /** The player's own machine, by name or address, without looking it up. */
    static boolean isLoopback(String host) {
        String lower = host.toLowerCase(Locale.ROOT);
        return lower.equals("localhost") || lower.equals("[::1]") || lower.equals("::1") || lower.matches("127(\\.\\d{1,3}){3}");
    }

    private static String string(JsonObject object, String field) {
        JsonElement value = object.get(field);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("The server's mod list has no text \"" + field + "\"" + where(object));
        }
        return value.getAsString();
    }

    private static int integer(JsonObject object, String field) {
        long value = number(object, field);
        if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("The server's mod list has an out-of-range \"" + field + "\"");
        }
        return (int) value;
    }

    private static long number(JsonObject object, String field) {
        JsonElement value = object.get(field);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("The server's mod list has no number \"" + field + "\"" + where(object));
        }
        try {
            return value.getAsJsonPrimitive().getAsBigDecimal().longValueExact();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("The server's mod list has a \"" + field + "\" that isn't a whole number" + where(object));
        }
    }

    private static String where(JsonObject object) {
        JsonElement id = object.get("id");
        return id != null && id.isJsonPrimitive() ? " for " + id.getAsString() : "";
    }
}
