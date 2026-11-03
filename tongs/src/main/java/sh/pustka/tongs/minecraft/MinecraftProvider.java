package sh.pustka.tongs.minecraft;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.gradle.api.GradleException;
import org.gradle.api.logging.Logger;

import sh.pustka.tongs.download.Download;
import sh.pustka.tongs.download.Downloader;

/**
 * Downloads a Minecraft version from Mojang into the shared Tongs cache. The client jar and
 * libraries go into a local Maven repository so Gradle and IDEs see them as ordinary modules.
 *
 * <p>Nothing here is ever redistributed: every file comes straight from Mojang onto the
 * developer's machine.
 */
public final class MinecraftProvider {
    private static final URI VERSION_MANIFEST = URI.create("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json");
    public static final String CLIENT_GROUP = "net.minecraft";
    public static final String CLIENT_MODULE = "minecraft-client";

    private final Path root;
    private final boolean offline;
    private final boolean refresh;
    private final Downloader downloader;
    private final Map<String, VersionMeta> metas = new HashMap<>();
    private final Map<String, GameLibraries> libraries = new HashMap<>();

    public MinecraftProvider(Path root, Logger logger, boolean offline, boolean refresh) {
        this.root = root;
        this.offline = offline;
        this.refresh = refresh;
        this.downloader = new Downloader(logger);
    }

    /** The local Maven repository holding the client jar and libraries. */
    public Path repository() {
        return root.resolve("repo");
    }

    public Path assetsDirectory() {
        return root.resolve("assets");
    }

    /** Path of the cached version JSON, downloading it first if needed. */
    public synchronized Path versionJson(String id) {
        Path file = root.resolve("versions").resolve(id).resolve(id + ".json");
        if (Files.isRegularFile(file) && (!refresh || offline)) {
            return file;
        }
        if (offline) {
            throw new GradleException("Minecraft " + id + " isn't downloaded yet, and Gradle is running offline.");
        }
        try {
            Path manifest = root.resolve("version_manifest_v2.json");
            downloader.fetch(new Download(VERSION_MANIFEST, manifest, null, -1));
            JsonObject entry = findVersion(manifest, id);
            downloader.download(new Download(URI.create(entry.get("url").getAsString()), file,
                    entry.get("sha1").getAsString(), -1));
            return file;
        } catch (IOException e) {
            throw new GradleException("Could not download the version JSON for Minecraft " + id, e);
        }
    }

    public synchronized VersionMeta meta(String id) {
        VersionMeta meta = metas.get(id);
        if (meta == null) {
            try {
                meta = VersionMeta.read(versionJson(id));
            } catch (IOException e) {
                throw new GradleException("Could not read the version JSON for Minecraft " + id, e);
            }
            metas.put(id, meta);
        }
        return meta;
    }

    /** Puts the client jar and every library this platform needs into the local repository. */
    public synchronized GameLibraries libraries(String id) {
        GameLibraries result = libraries.get(id);
        if (result == null) {
            try {
                result = install(meta(id));
            } catch (IOException e) {
                throw new GradleException("Could not download Minecraft " + id, e);
            }
            libraries.put(id, result);
        }
        return result;
    }

    private GameLibraries install(VersionMeta meta) throws IOException {
        Platform platform = Platform.current();
        Path repo = repository();
        Map<String, MavenCoordinate> modules = new LinkedHashMap<>();
        List<Download> downloads = new ArrayList<>();
        List<String> compile = new ArrayList<>();
        List<String> natives = new ArrayList<>();

        MavenCoordinate client = new MavenCoordinate(CLIENT_GROUP, CLIENT_MODULE, meta.id(), null);
        VersionMeta.Artifact clientJar = meta.download("client");
        downloads.add(new Download(clientJar.url(), repo.resolve(client.path("jar")), clientJar.sha1(), clientJar.size()));
        modules.put(client.pomPath(), client);
        compile.add(client.notation());

        Set<String> seen = new HashSet<>();
        for (VersionMeta.Library library : meta.libraries()) {
            if (library.artifact() == null || !Rules.allows(library.rules(), platform, Map.of())) {
                continue;
            }
            MavenCoordinate coordinate = MavenCoordinate.parse(library.name());
            if (!seen.add(coordinate.notation()) || !matchesArch(coordinate, platform)) {
                continue;
            }
            VersionMeta.Artifact artifact = library.artifact();
            downloads.add(new Download(artifact.url(), repo.resolve(coordinate.path("jar")), artifact.sha1(), artifact.size()));
            modules.putIfAbsent(coordinate.pomPath(), coordinate);
            // Classified jars hold native code: needed to run the game, never to compile against
            (coordinate.classifier() == null ? compile : natives).add(coordinate.notation());
        }

        if (offline) {
            for (Download download : downloads) {
                if (!Downloader.isPresent(download)) {
                    throw new GradleException("Minecraft " + meta.id() + " isn't fully downloaded yet, and Gradle is running offline.");
                }
            }
        } else {
            downloader.downloadAll("Minecraft " + meta.id() + " jars", downloads, 8);
        }
        for (MavenCoordinate module : modules.values()) {
            writePom(repo.resolve(module.pomPath()), module);
        }
        return new GameLibraries(compile, natives);
    }

    /**
     * Native jars for other CPU architectures share the OS rule with the right ones, so the
     * launcher would put all three Windows builds of each LWJGL module on the classpath.
     * LWJGL picks the right one at runtime either way; this just keeps the classpath honest.
     */
    private static boolean matchesArch(MavenCoordinate coordinate, Platform platform) {
        String classifier = coordinate.classifier();
        if (classifier == null) {
            return true;
        }
        if (classifier.endsWith("-arm64") || classifier.endsWith("-aarch_64")) {
            return platform.arch().equals("arm64");
        }
        if (classifier.endsWith("-x86_64")) {
            return platform.arch().equals("x86_64");
        }
        if (classifier.endsWith("-x86")) {
            return platform.arch().equals("x86");
        }
        return true;
    }

    /** Dependencies are already flattened in the version JSON, so the POM declares none. */
    private static void writePom(Path file, MavenCoordinate module) throws IOException {
        if (Files.isRegularFile(file)) {
            return;
        }
        String pom = """
                <?xml version="1.0" encoding="UTF-8"?>
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>%s</groupId>
                  <artifactId>%s</artifactId>
                  <version>%s</version>
                </project>
                """.formatted(module.group(), module.name(), module.version());
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(file.getParent(), file.getFileName().toString(), ".part");
        try {
            Files.writeString(temp, pom);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private JsonObject findVersion(Path manifestFile, String id) throws IOException {
        JsonObject manifest = JsonParser.parseString(Files.readString(manifestFile)).getAsJsonObject();
        for (JsonElement element : manifest.getAsJsonArray("versions")) {
            JsonObject version = element.getAsJsonObject();
            if (version.get("id").getAsString().equals(id)) {
                return version;
            }
        }
        String latest = manifest.getAsJsonObject("latest").get("release").getAsString();
        throw new GradleException("Mojang has no Minecraft version '" + id + "'. The latest release is " + latest + ".");
    }

    /**
     * Gradle notations for the installed jars.
     *
     * @param compile the client jar and the libraries mods compile against
     * @param natives jars holding native code, only needed at runtime
     */
    public record GameLibraries(List<String> compile, List<String> natives) {
    }
}
