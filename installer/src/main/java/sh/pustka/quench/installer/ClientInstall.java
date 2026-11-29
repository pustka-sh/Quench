package sh.pustka.quench.installer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Installs Quench into the official Minecraft Launcher's folder: a version that inherits from
 * vanilla and starts Quench's main class instead, the jars it needs under {@code libraries/}, and
 * an installation in {@code launcher_profiles.json} that picks it.
 */
final class ClientInstall {
    static final String MAIN_CLASS = "sh.pustka.quench.launch.QuenchClient";
    /** The launcher's profile files; the Microsoft Store build of the launcher used the second. */
    private static final String[] PROFILE_FILES = {"launcher_profiles.json", "launcher_profiles_microsoft_store.json"};
    private static final DateTimeFormatter VERSION_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx", Locale.ROOT);
    private static final DateTimeFormatter LAUNCHER_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT);
    private static final DateTimeFormatter BACKUP_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT);

    private final Bundle bundle;
    private final Path directory;
    private final Log log;

    ClientInstall(Bundle bundle, Path directory, Log log) {
        this.bundle = bundle;
        this.directory = directory;
        this.log = log;
    }

    /** The launcher's own folder on this system: %APPDATA%\.minecraft, ~/Library/Application Support/minecraft or ~/.minecraft. */
    static Path defaultDirectory() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String home = System.getProperty("user.home", ".");
        if (os.startsWith("windows")) {
            String appData = System.getenv("APPDATA");
            return Paths.get(appData != null ? appData : home, ".minecraft");
        }
        if (os.startsWith("mac")) {
            return Paths.get(home, "Library", "Application Support", "minecraft");
        }
        return Paths.get(home, ".minecraft");
    }

    /** The installation's key in launcher_profiles.json; one per Minecraft version, so updating Quench reuses it. */
    String profileKey() {
        return "quench-" + bundle.minecraft;
    }

    String profileName() {
        return "Quench " + bundle.minecraft;
    }

    /** @param cds whether the installation's JVM arguments keep a class data archive; see {@link JvmFlags#cds} */
    void install(boolean addProfile, boolean cds) throws IOException {
        if (!Files.isDirectory(directory)) {
            throw new InstallException("There's no Minecraft folder at " + directory
                    + ". Start the Minecraft Launcher once first, or give the folder with --dir.");
        }
        List<Object> libraries = new ArrayList<Object>();
        int copied = 0;
        for (Bundle.Library library : bundle.libraries) {
            byte[] bytes = bundle.read(library);
            String sha1 = Io.hash(bytes, "SHA-1");
            if (Io.writeIfDifferent(Io.inside(directory.resolve("libraries"), library.path), bytes, sha1)) {
                copied++;
            }
            libraries.add(libraryJson(library, sha1, bytes.length));
        }
        log.info("Copied " + copied + " of Quench's " + bundle.libraries.size() + " jars into " + directory.resolve("libraries")
                + (copied < bundle.libraries.size() ? "; the others were already there" : ""));

        String id = bundle.versionId();
        Path versionFile = directory.resolve("versions").resolve(id).resolve(id + ".json");
        Io.writeAtomically(versionFile, Json.write(versionJson(libraries)).getBytes(StandardCharsets.UTF_8));
        log.info("Wrote the version " + id + ", which starts Minecraft " + bundle.minecraft + " through Quench " + bundle.quench);
        Path vanilla = directory.resolve("versions").resolve(bundle.minecraft).resolve(bundle.minecraft + ".json");
        if (!Files.isRegularFile(vanilla)) {
            log.info("Minecraft " + bundle.minecraft + " itself isn't downloaded yet; the launcher downloads it the first time it starts Quench");
        }

        if (addProfile) {
            addProfile(JvmFlags.launcherJavaArgs(cds ? bundle.versionId() + ".jsa" : null));
        }
    }

    private Map<String, Object> versionJson(List<Object> libraries) {
        String now = ZonedDateTime.now(ZoneOffset.UTC).format(VERSION_TIME);
        Map<String, Object> json = new LinkedHashMap<String, Object>();
        json.put("id", bundle.versionId());
        // Everything else, from the game's libraries and arguments to its assets and Java, comes from vanilla's version
        json.put("inheritsFrom", bundle.minecraft);
        json.put("releaseTime", now);
        json.put("time", now);
        json.put("type", "release");
        json.put("mainClass", MAIN_CLASS);
        json.put("libraries", libraries);
        return json;
    }

    /** A library as vanilla lists its own: with its path, hash and size, so the launcher checks it and can fetch it again. */
    private static Map<String, Object> libraryJson(Bundle.Library library, String sha1, long size) {
        Map<String, Object> artifact = new LinkedHashMap<String, Object>();
        artifact.put("path", library.path);
        artifact.put("sha1", sha1);
        artifact.put("size", size);
        // Empty for snapshot builds of Quench, which no repository serves under this name; the copy here is the only one
        artifact.put("url", library.url());
        Map<String, Object> downloads = new LinkedHashMap<String, Object>();
        downloads.put("artifact", artifact);
        Map<String, Object> json = new LinkedHashMap<String, Object>();
        json.put("name", library.name);
        json.put("downloads", downloads);
        return json;
    }

    private void addProfile(String javaArgs) throws IOException {
        boolean found = false;
        for (String name : PROFILE_FILES) {
            Path file = directory.resolve(name);
            if (!Files.isRegularFile(file)) {
                continue;
            }
            found = true;
            Map<String, Object> root = Json.object(Json.parse(Io.readUtf8(file)), name);
            Map<String, Object> profiles = Json.childObject(root, "profiles", name + "'s profiles");
            String now = ZonedDateTime.now(ZoneOffset.UTC).format(LAUNCHER_TIME);
            Object existing = profiles.get(profileKey());
            if (existing == null) {
                Map<String, Object> profile = new LinkedHashMap<String, Object>();
                profile.put("created", now);
                profile.put("icon", QuenchIcon.dataUri());
                // In place of Mojang's defaults, which the launcher applies only to installations without JVM arguments
                profile.put("javaArgs", javaArgs);
                // The launcher lists installations by when they were last played, so this one comes first
                profile.put("lastUsed", now);
                profile.put("lastVersionId", bundle.versionId());
                profile.put("name", profileName());
                profile.put("type", "custom");
                profiles.put(profileKey(), profile);
                log.info("Added the installation \"" + profileName() + "\" to " + file);
            } else {
                // Updating Quench keeps what the player changed: its name, icon, game folder and JVM arguments.
                // An installation without JVM arguments has none the player set, so it gets Quench's
                Map<String, Object> profile = Json.object(existing, "The " + profileKey() + " profile");
                profile.put("lastUsed", now);
                profile.put("lastVersionId", bundle.versionId());
                if (!(profile.get("javaArgs") instanceof String) || ((String) profile.get("javaArgs")).trim().isEmpty()) {
                    profile.put("javaArgs", javaArgs);
                } else if (!javaArgs.equals(profile.get("javaArgs"))) {
                    log.info("Kept the installation's own JVM arguments. Quench's are: " + javaArgs);
                }
                log.info("Pointed the installation \"" + displayName(profile) + "\" in " + file + " at " + bundle.versionId());
            }
            backUp(file);
            Io.writeAtomically(file, Json.write(root).getBytes(StandardCharsets.UTF_8));
        }
        if (!found) {
            log.info("There's no launcher_profiles.json in " + directory + ", so no installation was added. Start the Minecraft Launcher once"
                    + " and run the installer again, or make an installation with the version " + bundle.versionId() + " yourself.");
        }
    }

    private String displayName(Map<String, Object> profile) {
        Object name = profile.get("name");
        return name instanceof String && !((String) name).isEmpty() ? (String) name : profileName();
    }

    /** Copies a launcher file before the installer changes it, next to it, stamped with the time. */
    private void backUp(Path file) throws IOException {
        Path backup = file.resolveSibling(file.getFileName() + ".quench-" + ZonedDateTime.now().format(BACKUP_STAMP) + ".bak");
        Files.copy(file, backup, StandardCopyOption.REPLACE_EXISTING);
        log.info("Backed up " + file.getFileName() + " to " + backup.getFileName());
    }

    /**
     * Takes out every version this installer's kind wrote for this Minecraft version, whatever
     * Quench version it was, the installation, and the jars no other version still uses.
     */
    void uninstall() throws IOException {
        Path versions = directory.resolve("versions");
        Set<String> candidates = new LinkedHashSet<String>();
        for (Bundle.Library library : bundle.libraries) {
            candidates.add(library.path);
        }
        int removed = 0;
        if (Files.isDirectory(versions)) {
            for (Path folder : quenchVersions(versions)) {
                candidates.addAll(libraryPaths(versionJson(folder)));
                Io.deleteTree(folder);
                log.info("Removed the version " + folder.getFileName());
                removed++;
            }
        }
        if (removed == 0) {
            log.info("There's no Quench version for Minecraft " + bundle.minecraft + " in " + versions);
        }

        for (String name : PROFILE_FILES) {
            Path file = directory.resolve(name);
            if (!Files.isRegularFile(file)) {
                continue;
            }
            Map<String, Object> root = Json.object(Json.parse(Io.readUtf8(file)), name);
            Object profiles = root.get("profiles");
            if (profiles instanceof Map && ((Map<?, ?>) profiles).containsKey(profileKey())) {
                backUp(file);
                ((Map<?, ?>) profiles).remove(profileKey());
                Io.writeAtomically(file, Json.write(root).getBytes(StandardCharsets.UTF_8));
                log.info("Removed the installation \"" + profileName() + "\" from " + file);
            }
        }

        // Fabric and other loaders use the same Mixin and ASM jars when their versions match
        Set<String> stillUsed = new HashSet<String>();
        if (Files.isDirectory(versions)) {
            try (DirectoryStream<Path> folders = Files.newDirectoryStream(versions)) {
                for (Path folder : folders) {
                    Map<String, Object> json = versionJson(folder);
                    if (json != null) {
                        stillUsed.addAll(libraryPaths(json));
                    }
                }
            }
        }
        Path libraries = directory.resolve("libraries");
        int deleted = 0;
        for (String path : candidates) {
            Path jar = Io.inside(libraries, path);
            if (!stillUsed.contains(path) && Files.isRegularFile(jar)) {
                Io.deleteAndPrune(jar, libraries);
                deleted++;
            }
        }
        log.info("Deleted " + deleted + (deleted == 1 ? " jar" : " jars") + " that no other version uses");
    }

    /** The version folders whose JSON starts Quench's client for this Minecraft version. */
    private List<Path> quenchVersions(Path versions) throws IOException {
        List<Path> found = new ArrayList<Path>();
        try (DirectoryStream<Path> folders = Files.newDirectoryStream(versions)) {
            for (Path folder : folders) {
                String id = folder.getFileName().toString();
                if (!id.startsWith("quench-") || !id.endsWith("-" + bundle.minecraft)) {
                    continue;
                }
                Map<String, Object> json = versionJson(folder);
                if (json != null && MAIN_CLASS.equals(json.get("mainClass")) && bundle.minecraft.equals(json.get("inheritsFrom"))) {
                    found.add(folder);
                }
            }
        }
        return found;
    }

    /** A version folder's JSON, or null if it has none or it can't be read. */
    private static Map<String, Object> versionJson(Path folder) {
        Path file = folder.resolve(folder.getFileName() + ".json");
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            return Json.object(Json.parse(Io.readUtf8(file)), file.toString());
        } catch (IOException | IllegalArgumentException e) {
            return null;
        }
    }

    /** The paths under libraries/ that a version JSON's libraries live at. */
    static Set<String> libraryPaths(Map<String, Object> version) {
        Set<String> paths = new HashSet<String>();
        Object libraries = version.get("libraries");
        if (!(libraries instanceof List)) {
            return paths;
        }
        for (Object entry : (List<?>) libraries) {
            if (!(entry instanceof Map)) {
                continue;
            }
            Map<?, ?> library = (Map<?, ?>) entry;
            Object downloads = library.get("downloads");
            if (downloads instanceof Map) {
                Object artifact = ((Map<?, ?>) downloads).get("artifact");
                if (artifact instanceof Map && ((Map<?, ?>) artifact).get("path") instanceof String) {
                    paths.add((String) ((Map<?, ?>) artifact).get("path"));
                }
                Object classifiers = ((Map<?, ?>) downloads).get("classifiers");
                if (classifiers instanceof Map) {
                    for (Object classified : ((Map<?, ?>) classifiers).values()) {
                        if (classified instanceof Map && ((Map<?, ?>) classified).get("path") instanceof String) {
                            paths.add((String) ((Map<?, ?>) classified).get("path"));
                        }
                    }
                }
            }
            if (library.get("name") instanceof String) {
                String path = mavenPath((String) library.get("name"));
                if (path != null) {
                    paths.add(path);
                }
            }
        }
        return paths;
    }

    /** {@code group:artifact:version[:classifier]} as a Maven path, or null if the name isn't one. */
    static String mavenPath(String name) {
        String[] parts = name.split(":");
        if (parts.length < 3 || parts.length > 4) {
            return null;
        }
        String file = parts[1] + "-" + parts[2] + (parts.length == 4 ? "-" + parts[3] : "") + ".jar";
        return parts[0].replace('.', '/') + "/" + parts[1] + "/" + parts[2] + "/" + file;
    }
}
