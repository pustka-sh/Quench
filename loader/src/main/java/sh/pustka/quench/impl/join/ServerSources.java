package sh.pustka.quench.impl.join;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * Where a server's players download its mods from, as the owner sets it in
 * {@code config/quench/sources.json}. Without the file, every mod is looked up on Modrinth by its
 * hash. The file names other sources, for mods Modrinth doesn't have:
 *
 * <pre>{@code
 * {
 *   "modrinth": true,
 *   "urls": {
 *     "examplemod": "https://maven.pustka.sh/releases/sh/pustka/quench/example-mod/1.0.0/example-mod-1.0.0.jar"
 *   }
 * }
 * }</pre>
 *
 * @param modrinth whether to look mods up on Modrinth by their hashes
 * @param urls     mod id to the URL its jar downloads from; HTTPS, with a {@code .sha512} next to it
 */
record ServerSources(boolean modrinth, Map<String, String> urls) {
    static final String FILE = "sources.json";

    ServerSources {
        urls = Map.copyOf(urls);
    }

    static ServerSources defaults() {
        return new ServerSources(true, Map.of());
    }

    /** The owner's file, or the defaults without one. Problems are added to the warnings, and the rest of the file still counts. */
    static ServerSources load(Path file, List<String> warnings) {
        String json;
        try {
            json = Files.readString(file);
        } catch (NoSuchFileException e) {
            return defaults();
        } catch (IOException e) {
            warnings.add(file + " can't be read, so mods are only looked up on Modrinth: " + e.getMessage());
            return defaults();
        }
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                warnings.add(file + " must hold a JSON object, so mods are only looked up on Modrinth");
                return defaults();
            }
            root = parsed.getAsJsonObject();
        } catch (JsonParseException e) {
            warnings.add(file + " isn't valid JSON, so mods are only looked up on Modrinth: " + e.getMessage());
            return defaults();
        }

        boolean modrinth = true;
        JsonElement modrinthValue = root.get("modrinth");
        if (modrinthValue != null) {
            if (modrinthValue.isJsonPrimitive() && modrinthValue.getAsJsonPrimitive().isBoolean()) {
                modrinth = modrinthValue.getAsBoolean();
            } else {
                warnings.add(file + ": \"modrinth\" must be true or false");
            }
        }
        Map<String, String> urls = new LinkedHashMap<>();
        JsonElement urlsValue = root.get("urls");
        if (urlsValue != null && !urlsValue.isJsonObject()) {
            warnings.add(file + ": \"urls\" must map mod ids to URLs");
        } else if (urlsValue != null) {
            for (Map.Entry<String, JsonElement> entry : urlsValue.getAsJsonObject().entrySet()) {
                JsonElement value = entry.getValue();
                if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
                    warnings.add(file + ": the URL for " + entry.getKey() + " must be text");
                    continue;
                }
                String url = value.getAsString();
                String problem = Manifest.urlProblem(url);
                if (problem != null) {
                    warnings.add(file + ": the URL for " + entry.getKey() + " " + problem + ", so it isn't used: " + url);
                    continue;
                }
                urls.put(entry.getKey(), url);
            }
        }
        for (String field : root.keySet()) {
            if (!field.equals("modrinth") && !field.equals("urls")) {
                warnings.add(file + ": unknown field \"" + field + "\"");
            }
        }
        return new ServerSources(modrinth, urls);
    }
}
