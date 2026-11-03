package sh.pustka.tongs.minecraft;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** A Mojang version JSON (e.g. 26.1.2.json): what to download and how to launch it. */
public final class VersionMeta {
    private final JsonObject json;

    private VersionMeta(JsonObject json) {
        this.json = json;
    }

    public static VersionMeta read(Path file) throws IOException {
        return new VersionMeta(JsonParser.parseString(Files.readString(file)).getAsJsonObject());
    }

    public String id() {
        return json.get("id").getAsString();
    }

    /** "release" or "snapshot". */
    public String type() {
        return json.get("type").getAsString();
    }

    public String mainClass() {
        return json.get("mainClass").getAsString();
    }

    public int javaMajorVersion() {
        JsonObject java = json.getAsJsonObject("javaVersion");
        return java == null ? 8 : java.get("majorVersion").getAsInt();
    }

    /** The "client" or "server" jar. */
    public Artifact download(String name) {
        JsonObject downloads = json.getAsJsonObject("downloads");
        JsonObject artifact = downloads == null ? null : downloads.getAsJsonObject(name);
        if (artifact == null) {
            throw new IllegalStateException("Minecraft " + id() + " has no " + name + " download");
        }
        return Artifact.of(artifact);
    }

    public AssetIndex assetIndex() {
        JsonObject index = json.getAsJsonObject("assetIndex");
        return new AssetIndex(index.get("id").getAsString(), URI.create(index.get("url").getAsString()),
                index.get("sha1").getAsString(), index.get("size").getAsLong());
    }

    public List<Library> libraries() {
        List<Library> libraries = new ArrayList<>();
        for (JsonElement element : json.getAsJsonArray("libraries")) {
            JsonObject library = element.getAsJsonObject();
            JsonObject downloads = library.getAsJsonObject("downloads");
            JsonObject artifact = downloads == null ? null : downloads.getAsJsonObject("artifact");
            libraries.add(new Library(
                    library.get("name").getAsString(),
                    artifact == null ? null : Artifact.of(artifact),
                    library.getAsJsonArray("rules")));
        }
        return libraries;
    }

    /** The "jvm", "game" or "default-user-jvm" argument list, or an empty one if this version has none. */
    public JsonArray arguments(String kind) {
        JsonObject arguments = json.getAsJsonObject("arguments");
        JsonArray list = arguments == null ? null : arguments.getAsJsonArray(kind);
        return list == null ? new JsonArray() : list;
    }

    public record Artifact(URI url, String sha1, long size) {
        static Artifact of(JsonObject json) {
            return new Artifact(URI.create(json.get("url").getAsString()), json.get("sha1").getAsString(),
                    json.get("size").getAsLong());
        }
    }

    public record AssetIndex(String id, URI url, String sha1, long size) {
    }

    /** @param artifact the jar to download, or null for entries that carry no artifact */
    public record Library(String name, Artifact artifact, JsonArray rules) {
    }
}
