package sh.pustka.quench.impl.join;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * Modrinth's API, version 2. The server looks its mods up by hash to learn their project and
 * version ids, and the client asks for a version's files to get each file's URL and Modrinth's
 * own hash. {@code -Dquench.modrinth.api} points it somewhere else, which tests use.
 */
final class Modrinth {
    static final String DEFAULT_API = "https://api.modrinth.com/v2";
    /** Hashes per lookup request, so a big server's request body stays small. */
    private static final int BATCH = 500;

    private Modrinth() {
    }

    static String api() {
        String api = System.getProperty("quench.modrinth.api", DEFAULT_API);
        return api.endsWith("/") ? api.substring(0, api.length() - 1) : api;
    }

    /** The project and version each SHA-512 belongs to, for the ones Modrinth knows. */
    static Map<String, Manifest.Modrinth> lookUp(Collection<String> sha512s) throws IOException {
        Map<String, Manifest.Modrinth> found = new HashMap<>();
        List<String> all = new ArrayList<>(sha512s);
        for (int start = 0; start < all.size(); start += BATCH) {
            JsonObject body = new JsonObject();
            JsonArray hashes = new JsonArray();
            all.subList(start, Math.min(all.size(), start + BATCH)).forEach(hashes::add);
            body.add("hashes", hashes);
            body.addProperty("algorithm", "sha512");
            JsonObject answer = object(Http.postJson(api() + "/version_files", body.toString()), "version_files");
            for (Map.Entry<String, JsonElement> entry : answer.entrySet()) {
                if (!entry.getValue().isJsonObject()) {
                    continue;
                }
                JsonObject version = entry.getValue().getAsJsonObject();
                String id = text(version, "id");
                String project = text(version, "project_id");
                if (id != null && project != null) {
                    found.put(entry.getKey().toLowerCase(Locale.ROOT), new Manifest.Modrinth(project, id));
                }
            }
        }
        return found;
    }

    /** A version's file as Modrinth publishes it. */
    record VersionFile(String url, String sha512, long size) {
    }

    /**
     * The file with this SHA-512 in the version the server named. Its URL comes from Modrinth,
     * never from the server, and must be on Modrinth's own hosts.
     */
    static VersionFile file(Manifest.Modrinth source, String sha512) throws IOException {
        String url = api() + "/version/" + source.version();
        JsonObject version = object(Http.get(url), "version " + source.version());
        if (!source.project().equals(text(version, "project_id"))) {
            throw new IOException("Modrinth's version " + source.version() + " belongs to another project than the server says, "
                    + text(version, "project_id") + " rather than " + source.project());
        }
        JsonElement files = version.get("files");
        if (files != null && files.isJsonArray()) {
            for (JsonElement element : files.getAsJsonArray()) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject file = element.getAsJsonObject();
                JsonElement hashes = file.get("hashes");
                String published = hashes != null && hashes.isJsonObject() ? text(hashes.getAsJsonObject(), "sha512") : null;
                if (published == null || !published.equalsIgnoreCase(sha512)) {
                    continue;
                }
                String fileUrl = text(file, "url");
                if (fileUrl == null || !onModrinth(fileUrl)) {
                    throw new IOException("Modrinth gives the file a URL outside its own hosts: " + fileUrl);
                }
                JsonElement size = file.get("size");
                long bytes = size != null && size.isJsonPrimitive() && size.getAsJsonPrimitive().isNumber() ? size.getAsLong() : -1;
                return new VersionFile(fileUrl, published.toLowerCase(Locale.ROOT), bytes);
            }
        }
        throw new IOException("Modrinth's version " + source.version() + " has no file with the SHA-512 the server gives");
    }

    /** True for Modrinth's own hosts, or with {@code quench.modrinth.api} set, that API's host. */
    static boolean onModrinth(String url) {
        if (Manifest.urlProblem(url) != null) {
            return false;
        }
        String host = URI.create(url).getHost().toLowerCase(Locale.ROOT);
        if (host.equals("modrinth.com") || host.endsWith(".modrinth.com")) {
            return true;
        }
        String api = api();
        return !api.equals(DEFAULT_API) && host.equalsIgnoreCase(URI.create(api).getHost());
    }

    private static JsonObject object(String json, String what) throws IOException {
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (parsed.isJsonObject()) {
                return parsed.getAsJsonObject();
            }
        } catch (JsonParseException e) {
            throw new IOException("Modrinth's answer for " + what + " isn't valid JSON", e);
        }
        throw new IOException("Modrinth's answer for " + what + " isn't a JSON object");
    }

    private static String text(JsonObject object, String field) {
        JsonElement value = object.get(field);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() ? value.getAsString() : null;
    }
}
