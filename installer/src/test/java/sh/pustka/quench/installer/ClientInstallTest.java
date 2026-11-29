package sh.pustka.quench.installer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ClientInstallTest {
    /** A launcher file with what the installer must leave alone: other profiles, fields it doesn't know, big numbers. */
    private static final String PROFILES = """
            {
              "profiles" : {
                "64ed7b4a" : {
                  "created" : "1970-01-02T00:00:00.000Z",
                  "icon" : "Grass",
                  "lastUsed" : "2026-08-09T03:27:25.817Z",
                  "lastVersionId" : "latest-release",
                  "name" : "",
                  "type" : "latest-release"
                },
                "b0f9efe4" : {
                  "created" : "2026-06-20T03:18:23.100Z",
                  "icon" : "Furnace",
                  "javaArgs" : "-Xms2G -Xmx4G -XX:+UseZGC",
                  "lastVersionId" : "26.1.2",
                  "name" : "Mine",
                  "type" : "custom",
                  "someFutureField" : [1, 2.50, true, null, {"nested" : "yes"}]
                }
              },
              "settings" : {
                "deviceId" : 9084454360494818406,
                "enableSnapshots" : false,
                "profileSorting" : "ByLastPlayed"
              },
              "version" : 6
            }
            """;

    @TempDir
    Path minecraft;
    private Bundle bundle;
    private final List<String> log = new ArrayList<>();

    @BeforeEach
    void loadBundle() throws IOException {
        bundle = Bundle.load();
    }

    private ClientInstall installer() {
        return new ClientInstall(bundle, minecraft, log::add);
    }

    private Map<String, Object> read(Path file) throws IOException {
        return Json.object(Json.parse(Files.readString(file)), file.toString());
    }

    private Map<String, Object> profiles(Path file) throws IOException {
        return Json.object(read(file).get("profiles"), "profiles");
    }

    @Test
    void installsTheVersionItsJarsAndAnInstallation() throws IOException {
        Path profilesFile = minecraft.resolve("launcher_profiles.json");
        Files.writeString(profilesFile, PROFILES);

        installer().install(true, false);

        String id = bundle.versionId();
        Map<String, Object> version = read(minecraft.resolve("versions").resolve(id).resolve(id + ".json"));
        assertEquals(id, version.get("id"));
        assertEquals(bundle.minecraft, version.get("inheritsFrom"));
        assertEquals(ClientInstall.MAIN_CLASS, version.get("mainClass"));
        assertEquals("release", version.get("type"));

        List<Object> libraries = Json.array(version.get("libraries"), "libraries");
        assertEquals(bundle.libraries.size(), libraries.size());
        // Quench comes first on the class path, ahead of Mixin and ASM
        assertEquals("sh.pustka.quench:quench:" + bundle.quench, Json.object(libraries.get(0), "library").get("name"));
        for (int i = 0; i < libraries.size(); i++) {
            Bundle.Library expected = bundle.libraries.get(i);
            Map<String, Object> library = Json.object(libraries.get(i), "library");
            Map<String, Object> artifact = Json.object(Json.object(library.get("downloads"), "downloads").get("artifact"), "artifact");
            Path jar = minecraft.resolve("libraries").resolve(expected.path);
            assertEquals(expected.name, library.get("name"));
            assertEquals(expected.path, artifact.get("path"));
            assertEquals(Io.hash(jar, "SHA-1"), artifact.get("sha1"), expected.name);
            assertEquals(Long.toString(Files.size(jar)), artifact.get("size").toString());
            assertEquals(expected.url(), artifact.get("url"));
            // Only a snapshot build of Quench itself has no URL a launcher could fetch it from again
            boolean snapshotLoader = expected.isLoader() && bundle.quench.endsWith("-SNAPSHOT");
            assertEquals(snapshotLoader, expected.url().isEmpty(), expected.name);
        }

        Map<String, Object> original = Json.object(Json.parse(PROFILES), "original");
        Map<String, Object> after = read(profilesFile);
        Map<String, Object> afterProfiles = Json.object(after.get("profiles"), "profiles");
        Map<String, Object> originalProfiles = Json.object(original.get("profiles"), "profiles");
        for (String key : originalProfiles.keySet()) {
            assertEquals(originalProfiles.get(key), afterProfiles.get(key), "profile " + key + " must be untouched");
        }
        assertEquals(original.get("settings"), after.get("settings"));
        assertEquals(original.get("version"), after.get("version"));

        Map<String, Object> quench = Json.object(afterProfiles.get("quench-" + bundle.minecraft), "Quench's profile");
        assertEquals(id, quench.get("lastVersionId"));
        assertEquals("custom", quench.get("type"));
        assertEquals("Quench " + bundle.minecraft, quench.get("name"));
        assertTrue(quench.get("icon").toString().startsWith("data:image/png;base64,"));
        assertEquals(JvmFlags.launcherJavaArgs(null), quench.get("javaArgs"));
        assertTrue(quench.get("javaArgs").toString().startsWith("-Xms512M -Xmx4G "), quench.get("javaArgs").toString());

        try (Stream<Path> files = Files.list(minecraft)) {
            Path backup = files.filter(file -> file.getFileName().toString().matches("launcher_profiles\\.json\\.quench-\\d{8}-\\d{6}\\.bak"))
                    .findFirst().orElseThrow();
            assertEquals(PROFILES, Files.readString(backup));
        }
    }

    @Test
    void installingAgainKeepsWhatThePlayerChanged() throws IOException {
        Path profilesFile = minecraft.resolve("launcher_profiles.json");
        Files.writeString(profilesFile, PROFILES);
        installer().install(true, false);

        Map<String, Object> root = read(profilesFile);
        Map<String, Object> quench = Json.object(Json.object(root.get("profiles"), "profiles").get("quench-" + bundle.minecraft), "Quench");
        quench.put("name", "My Quench");
        quench.put("javaArgs", "-Xmx8G");
        quench.put("lastVersionId", "quench-0.0.1-" + bundle.minecraft);
        Files.writeString(profilesFile, Json.write(root));

        installer().install(true, false);

        Map<String, Object> profiles = profiles(profilesFile);
        assertEquals(3, profiles.size());
        Map<String, Object> again = Json.object(profiles.get("quench-" + bundle.minecraft), "Quench");
        assertEquals("My Quench", again.get("name"));
        assertEquals("-Xmx8G", again.get("javaArgs"));
        assertEquals(bundle.versionId(), again.get("lastVersionId"));
        assertTrue(log.stream().anyMatch(line -> line.contains("the others were already there")), String.valueOf(log));
    }

    @Test
    void anInstallationWithoutJvmArgumentsGetsQuenchsOnUpdate() throws IOException {
        Path profilesFile = minecraft.resolve("launcher_profiles.json");
        Files.writeString(profilesFile, PROFILES);
        installer().install(true, false);
        Map<String, Object> root = read(profilesFile);
        Map<String, Object> quench = Json.object(Json.object(root.get("profiles"), "profiles").get("quench-" + bundle.minecraft), "Quench");
        // As an installer from before the flags were measured left it
        quench.remove("javaArgs");
        Files.writeString(profilesFile, Json.write(root));

        installer().install(true, false);

        assertEquals(JvmFlags.launcherJavaArgs(null),
                Json.object(profiles(profilesFile).get("quench-" + bundle.minecraft), "Quench").get("javaArgs"));
    }

    @Test
    void keepsAClassDataArchiveWhenAsked() throws IOException {
        Files.writeString(minecraft.resolve("launcher_profiles.json"), PROFILES);

        installer().install(true, true);

        String javaArgs = Json.object(profiles(minecraft.resolve("launcher_profiles.json")).get("quench-" + bundle.minecraft), "Quench")
                .get("javaArgs").toString();
        // Relative to the game's folder, where the launcher starts the game, so no path with spaces gets in
        assertTrue(javaArgs.endsWith(" -XX:+AutoCreateSharedArchive -XX:SharedArchiveFile=.quench/" + bundle.versionId() + ".jsa"), javaArgs);
        assertTrue(javaArgs.startsWith(JvmFlags.launcherJavaArgs(null)), javaArgs);
    }

    @Test
    void canLeaveTheProfilesAlone() throws IOException {
        Path profilesFile = minecraft.resolve("launcher_profiles.json");
        Files.writeString(profilesFile, PROFILES);

        installer().install(false, false);

        assertEquals(PROFILES, Files.readString(profilesFile));
        assertTrue(Files.isDirectory(minecraft.resolve("versions").resolve(bundle.versionId())));
        try (Stream<Path> files = Files.list(minecraft)) {
            assertEquals(0, files.filter(file -> file.getFileName().toString().endsWith(".bak")).count());
        }
    }

    @Test
    void updatesTheMicrosoftStoreLaunchersProfilesToo() throws IOException {
        Files.writeString(minecraft.resolve("launcher_profiles.json"), PROFILES);
        Files.writeString(minecraft.resolve("launcher_profiles_microsoft_store.json"), PROFILES);

        installer().install(true, false);

        assertNotNull(profiles(minecraft.resolve("launcher_profiles.json")).get("quench-" + bundle.minecraft));
        assertNotNull(profiles(minecraft.resolve("launcher_profiles_microsoft_store.json")).get("quench-" + bundle.minecraft));
    }

    @Test
    void installsTheVersionEvenWithoutALauncherProfilesFile() throws IOException {
        installer().install(true, false);

        assertTrue(Files.isRegularFile(minecraft.resolve("versions").resolve(bundle.versionId()).resolve(bundle.versionId() + ".json")));
        assertTrue(log.stream().anyMatch(line -> line.contains("no launcher_profiles.json")), String.valueOf(log));
    }

    @Test
    void saysWhenThereIsNoMinecraftFolder() {
        InstallException e = assertThrows(InstallException.class,
                () -> new ClientInstall(bundle, minecraft.resolve("missing"), log::add).install(true, false));
        assertTrue(e.getMessage().contains("Start the Minecraft Launcher once"), e.getMessage());
    }

    @Test
    void uninstallTakesQuenchOutButKeepsJarsOtherVersionsUse() throws IOException {
        Path profilesFile = minecraft.resolve("launcher_profiles.json");
        Files.writeString(profilesFile, PROFILES);
        installer().install(true, false);

        // An older Quench for the same Minecraft, with a loader jar of its own
        String oldId = "quench-0.0.9-" + bundle.minecraft;
        String oldJar = "sh/pustka/quench/quench/0.0.9/quench-0.0.9.jar";
        Files.createDirectories(minecraft.resolve("libraries").resolve(oldJar).getParent());
        Files.writeString(minecraft.resolve("libraries").resolve(oldJar), "old");
        writeVersion(oldId, """
                {"id": "%s", "inheritsFrom": "%s", "mainClass": "%s",
                 "libraries": [{"name": "sh.pustka.quench:quench:0.0.9", "downloads": {"artifact": {"path": "%s"}}}]}
                """.formatted(oldId, bundle.minecraft, ClientInstall.MAIN_CLASS, oldJar));
        // Another loader that runs on the same ASM
        String fabricId = "fabric-loader-0.20.1-" + bundle.minecraft;
        writeVersion(fabricId, """
                {"id": "%s", "inheritsFrom": "%s", "mainClass": "net.fabricmc.loader.impl.launch.knot.KnotClient",
                 "libraries": [{"name": "org.ow2.asm:asm:9.10.1", "url": "https://maven.fabricmc.net/"}]}
                """.formatted(fabricId, bundle.minecraft));

        installer().uninstall();

        Path versions = minecraft.resolve("versions");
        assertFalse(Files.exists(versions.resolve(bundle.versionId())));
        assertFalse(Files.exists(versions.resolve(oldId)));
        assertTrue(Files.exists(versions.resolve(fabricId)));

        Path libraries = minecraft.resolve("libraries");
        assertFalse(Files.exists(libraries.resolve("sh")), "Quench's jars and their emptied folders are gone");
        assertFalse(Files.exists(libraries.resolve("net/fabricmc")), "nothing else uses this Mixin");
        assertTrue(Files.exists(libraries.resolve("org/ow2/asm/asm/9.10.1/asm-9.10.1.jar")), "Fabric's version still uses ASM");
        assertFalse(Files.exists(libraries.resolve("org/ow2/asm/asm-tree")));

        Map<String, Object> profiles = profiles(profilesFile);
        assertFalse(profiles.containsKey("quench-" + bundle.minecraft));
        assertEquals(Json.object(Json.parse(PROFILES), "original").get("profiles"), profiles);
    }

    private void writeVersion(String id, String json) throws IOException {
        Path file = minecraft.resolve("versions").resolve(id).resolve(id + ".json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, json);
    }

    @Test
    void mavenPathsOfLibraryNames() {
        assertEquals("org/ow2/asm/asm/9.10.1/asm-9.10.1.jar", ClientInstall.mavenPath("org.ow2.asm:asm:9.10.1"));
        assertEquals("org/lwjgl/lwjgl/3.4.3/lwjgl-3.4.3-natives-windows.jar", ClientInstall.mavenPath("org.lwjgl:lwjgl:3.4.3:natives-windows"));
        assertEquals(null, ClientInstall.mavenPath("nonsense"));
    }
}
