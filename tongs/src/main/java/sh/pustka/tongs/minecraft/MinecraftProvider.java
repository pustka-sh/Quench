package sh.pustka.tongs.minecraft;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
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
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.gradle.api.GradleException;
import org.gradle.api.logging.Logger;

import sh.pustka.tongs.download.Download;
import sh.pustka.tongs.download.Downloader;
import sh.pustka.tongs.sources.LineMap;
import sh.pustka.tongs.sources.LineNumberRemapper;

/**
 * Downloads a Minecraft version from Mojang into the shared Tongs cache. The client and server
 * jars and their libraries go into a local Maven repository so Gradle and IDEs see them as
 * ordinary modules.
 *
 * <p>Nothing here is ever redistributed: every file comes straight from Mojang onto the
 * developer's machine.
 */
public final class MinecraftProvider {
    private static final URI VERSION_MANIFEST = URI.create("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json");
    public static final String MINECRAFT_GROUP = "net.minecraft";
    public static final String CLIENT_MODULE = "minecraft-client";
    public static final String SERVER_MODULE = "minecraft-server";
    /** Copies of the client and server jars whose line numbers match the decompiled sources. */
    public static final String CLIENT_LINE_MAPPED_MODULE = "minecraft-client-linemapped";
    public static final String SERVER_LINE_MAPPED_MODULE = "minecraft-server-linemapped";

    private final Path root;
    private final Logger logger;
    private final boolean offline;
    private final boolean refresh;
    private final Downloader downloader;
    private final Map<String, VersionMeta> metas = new HashMap<>();
    private final Map<String, GameLibraries> libraries = new HashMap<>();
    private final Map<String, ServerFiles> servers = new HashMap<>();

    public MinecraftProvider(Path root, Logger logger, boolean offline, boolean refresh) {
        this.root = root;
        this.logger = logger;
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

    /**
     * Downloads the dedicated server and unpacks it into the local repository. Mojang ships
     * the server as a bundler jar holding the real server jar and its libraries, each listed
     * with a SHA-256.
     */
    public synchronized ServerFiles server(String id) {
        ServerFiles result = servers.get(id);
        if (result == null) {
            try {
                result = installServer(meta(id));
            } catch (IOException e) {
                throw new GradleException("Could not set up the Minecraft " + id + " server", e);
            }
            servers.put(id, result);
        }
        return result;
    }

    /**
     * Where genSources puts a version's sources: the sources jars go next to the jars they
     * describe in the local repository, so IDEs attach them on their own; the line map, the
     * decompiler's log and the stamp saying what made them go in a folder of their own.
     */
    public SourcesFiles sources(String id) {
        Path repo = repository();
        Path directory = root.resolve("sources").resolve(id);
        MavenCoordinate client = new MavenCoordinate(MINECRAFT_GROUP, CLIENT_MODULE, id, null);
        MavenCoordinate mapped = new MavenCoordinate(MINECRAFT_GROUP, CLIENT_LINE_MAPPED_MODULE, id, null);
        return new SourcesFiles(directory.resolve("stamp.json"), directory.resolve("linemap.txt"), directory.resolve("vineflower.log"),
                repo.resolve(client.path("jar")), repo.resolve(mapped.path("jar")),
                repo.resolve(new MavenCoordinate(MINECRAFT_GROUP, CLIENT_LINE_MAPPED_MODULE, id, "sources").path("jar")),
                repo.resolve(new MavenCoordinate(MINECRAFT_GROUP, CLIENT_MODULE, id, "sources").path("jar")));
    }

    /** Whether genSources has made this version's sources and line-mapped client with the stamp given. */
    public boolean hasSources(String id, String stamp) {
        SourcesFiles files = sources(id);
        try {
            return Files.isRegularFile(files.stamp()) && Files.readString(files.stamp()).equals(stamp)
                    && Files.isRegularFile(files.lineMap()) && Files.isRegularFile(files.lineMappedClientJar())
                    && Files.isRegularFile(files.sourcesJar());
        } catch (IOException e) {
            return false;
        }
    }

    /** The line-mapped client's notation, once genSources has made it; its POM is written here. */
    public synchronized String lineMappedClient(String id) {
        MavenCoordinate mapped = new MavenCoordinate(MINECRAFT_GROUP, CLIENT_LINE_MAPPED_MODULE, id, null);
        try {
            writePom(repository().resolve(mapped.pomPath()), mapped);
        } catch (IOException e) {
            throw new GradleException("Could not set up the line-mapped Minecraft " + id + " client", e);
        }
        return mapped.notation();
    }

    /**
     * The line-mapped dedicated server's notation, making it from the unpacked server and the line
     * map the first time, or again when the sources were made anew. The server's classes are the
     * client's, byte for byte, so the client's line map fits them.
     *
     * @param stamp the stamp of the sources the line map belongs to
     */
    public synchronized String lineMappedServer(String id, String stamp) {
        server(id);
        SourcesFiles files = sources(id);
        MavenCoordinate original = new MavenCoordinate(MINECRAFT_GROUP, SERVER_MODULE, id, null);
        MavenCoordinate mapped = new MavenCoordinate(MINECRAFT_GROUP, SERVER_LINE_MAPPED_MODULE, id, null);
        Path jar = repository().resolve(mapped.path("jar"));
        Path madeWith = files.stamp().resolveSibling("server-stamp.json");
        try {
            if (!Files.isRegularFile(jar) || !Files.isRegularFile(madeWith) || !Files.readString(madeWith).equals(stamp)) {
                logger.lifecycle("Tongs: matching the Minecraft {} server's line numbers to the sources", id);
                LineNumberRemapper.remapJar(repository().resolve(original.path("jar")), jar, LineMap.read(files.lineMap()));
                Files.writeString(madeWith, stamp);
            }
            writePom(repository().resolve(mapped.pomPath()), mapped);
        } catch (IOException e) {
            throw new GradleException("Could not make the line-mapped Minecraft " + id + " server", e);
        }
        return mapped.notation();
    }

    /** The jars the client compiles against, other than the client itself, as files; downloads them first if needed. */
    public List<Path> libraryJars(String id) {
        List<Path> jars = new ArrayList<>();
        String client = new MavenCoordinate(MINECRAFT_GROUP, CLIENT_MODULE, id, null).notation();
        for (String notation : libraries(id).compile()) {
            if (!notation.equals(client)) {
                jars.add(repository().resolve(MavenCoordinate.parse(notation).path("jar")));
            }
        }
        return jars;
    }

    private ServerFiles installServer(VersionMeta meta) throws IOException {
        VersionMeta.Artifact server = meta.download("server");
        Download bundle = new Download(server.url(), root.resolve("versions").resolve(meta.id()).resolve("server-bundle.jar"),
                server.sha1(), server.size());
        if (!offline) {
            if (!Downloader.isPresent(bundle)) {
                logger.lifecycle("Tongs: downloading the Minecraft {} server", meta.id());
                downloader.fetch(bundle);
            }
        } else if (!Downloader.isPresent(bundle)) {
            throw new GradleException("The Minecraft " + meta.id() + " server isn't downloaded yet, and Gradle is running offline.");
        }

        Path repo = repository();
        List<String> runtime = new ArrayList<>();
        Map<String, MavenCoordinate> modules = new LinkedHashMap<>();
        String mainClass;
        try (ZipFile zip = new ZipFile(bundle.target().toFile())) {
            mainClass = readEntry(zip, "META-INF/main-class").strip();

            MavenCoordinate serverJar = new MavenCoordinate(MINECRAFT_GROUP, SERVER_MODULE, meta.id(), null);
            BundledFile version = bundledFiles(zip, "META-INF/versions.list").stream()
                    .filter(file -> file.id().equals(meta.id()))
                    .findFirst()
                    .orElseThrow(() -> new GradleException("The server bundle for " + meta.id() + " doesn't contain that version"));
            // Checked every time: Mojang occasionally republishes a version under the same id
            extract(zip, "META-INF/versions/" + version.path(), repo.resolve(serverJar.path("jar")), version.sha256(), true);
            runtime.add(serverJar.notation());
            modules.put(serverJar.pomPath(), serverJar);

            for (BundledFile library : bundledFiles(zip, "META-INF/libraries.list")) {
                MavenCoordinate coordinate = MavenCoordinate.parse(library.id());
                extract(zip, "META-INF/libraries/" + library.path(), repo.resolve(coordinate.path("jar")), library.sha256(), false);
                runtime.add(coordinate.notation());
                modules.putIfAbsent(coordinate.pomPath(), coordinate);
            }
        }
        for (MavenCoordinate module : modules.values()) {
            writePom(repo.resolve(module.pomPath()), module);
        }
        return new ServerFiles(mainClass, runtime);
    }

    /**
     * Copies a bundled jar into the repository unless it's already there. Libraries the client
     * download already verified are trusted; the server jar itself is re-hashed when asked.
     */
    private static void extract(ZipFile zip, String entryName, Path target, String sha256, boolean verifyExisting) throws IOException {
        if (Files.isRegularFile(target) && (!verifyExisting || Downloader.hash(target, "SHA-256").equalsIgnoreCase(sha256))) {
            return;
        }
        ZipEntry entry = zip.getEntry(entryName);
        if (entry == null) {
            throw new GradleException("The server bundle is missing " + entryName);
        }
        Files.createDirectories(target.getParent());
        Path temp = Files.createTempFile(target.getParent(), target.getFileName().toString(), ".part");
        try {
            try (InputStream in = zip.getInputStream(entry)) {
                Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
            }
            String actual = Downloader.hash(temp, "SHA-256");
            if (!actual.equalsIgnoreCase(sha256)) {
                throw new GradleException("SHA-256 mismatch for " + entryName + " in the server bundle: expected " + sha256 + ", got " + actual);
            }
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** Reads a bundler list: one "sha256 TAB id TAB path" line per file. */
    private static List<BundledFile> bundledFiles(ZipFile zip, String entryName) throws IOException {
        List<BundledFile> files = new ArrayList<>();
        for (String line : readEntry(zip, entryName).split("\\R")) {
            if (line.isBlank()) {
                continue;
            }
            String[] parts = line.split("\t");
            if (parts.length != 3) {
                throw new GradleException("Unexpected line in " + entryName + " of the server bundle: " + line);
            }
            files.add(new BundledFile(parts[0], parts[1], parts[2]));
        }
        return files;
    }

    private static String readEntry(ZipFile zip, String entryName) throws IOException {
        ZipEntry entry = zip.getEntry(entryName);
        if (entry == null) {
            throw new GradleException("The server bundle is missing " + entryName + "; Mojang may have changed its format");
        }
        try (InputStream in = zip.getInputStream(entry)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private record BundledFile(String sha256, String id, String path) {
    }

    private GameLibraries install(VersionMeta meta) throws IOException {
        Platform platform = Platform.current();
        Path repo = repository();
        Map<String, MavenCoordinate> modules = new LinkedHashMap<>();
        List<Download> downloads = new ArrayList<>();
        List<String> compile = new ArrayList<>();
        List<String> natives = new ArrayList<>();

        MavenCoordinate client = new MavenCoordinate(MINECRAFT_GROUP, CLIENT_MODULE, meta.id(), null);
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

    /**
     * The unpacked dedicated server.
     *
     * @param mainClass the server's main class, as the bundler names it
     * @param runtime   Gradle notations for the server jar and every library it runs with
     */
    public record ServerFiles(String mainClass, List<String> runtime) {
    }

    /**
     * A version's decompiled sources and what goes with them.
     *
     * @param stamp               what made the sources, written last, so it's there only when everything else is
     * @param lineMap             where each compiled line of the client ends up in the sources
     * @param clientJar           Mojang's client jar, as downloaded
     * @param lineMappedClientJar the client with line numbers that match the sources
     * @param sourcesJar          the sources, next to the line-mapped client
     * @param clientSourcesJar    the same sources next to Mojang's jar, for reading; its lines don't match them
     */
    public record SourcesFiles(Path stamp, Path lineMap, Path log, Path clientJar, Path lineMappedClientJar, Path sourcesJar,
                               Path clientSourcesJar) {
    }
}
