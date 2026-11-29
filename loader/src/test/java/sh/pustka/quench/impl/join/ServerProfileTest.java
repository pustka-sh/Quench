package sh.pustka.quench.impl.join;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A server's profile folder: what a manifest needs downloaded, what's kept, and whether the game could start with it. */
class ServerProfileTest {
    @TempDir
    Path game;

    /** A mod jar holding just its quench.mod.json. */
    static byte[] modJar(String id, String environment, String extra) throws IOException {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("quench.mod.json"));
            zip.write(("{\"schema\": 1, \"id\": \"" + id + "\", \"version\": \"1.0.0\", \"environment\": \"" + environment + "\"" + extra + "}")
                    .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    private static Manifest.Mod mod(String id, byte[] jar, Manifest.Source source) {
        return new Manifest.Mod(id, id, "1.0.0", id + "-1.0.0.jar", jar.length, Hashes.sha512(jar), source);
    }

    private static final Manifest.Source SOURCE = new Manifest.Url("https://maven.example.com/x.jar");

    @Test
    void anAddressBecomesAFolderNameTheLaunchAccepts() {
        assertEquals("play.example.com", ServerProfile.key("Play.Example.com"));
        assertEquals("127.0.0.1_25566", ServerProfile.key("127.0.0.1:25566"));
        assertEquals("server___1__25565", ServerProfile.key("[::1]:25565"));
        assertEquals("example.com_", ServerProfile.key("example.com."));
        assertEquals("server-con", ServerProfile.key("con"));
        assertEquals("server-nul.lan", ServerProfile.key("NUL.lan"));
        assertEquals("a__b", ServerProfile.key("a..b"));
        String longKey = ServerProfile.key("x".repeat(100) + ".example.com");
        assertEquals(64, longKey.length());
        for (String key : List.of("play.example.com", "127.0.0.1_25566", "server___1__25565", longKey)) {
            assertTrue(key.matches("[a-z0-9][a-z0-9._-]{0,63}") && !key.contains(".."), key);
        }
    }

    @Test
    void thePlanDownloadsOnlyWhatIsMissing() throws IOException {
        byte[] rubies = modJar("rubies", "*", "");
        byte[] appleskin = modJar("appleskin", "*", "");
        ServerProfile profile = ServerProfile.of(game, "play.example.com");
        Files.createDirectories(profile.mods());
        // The player renamed it; it's still found by its hash
        Files.write(profile.mods().resolve("renamed.jar"), appleskin);
        Manifest manifest = new Manifest("26.3", "0.1.0", List.of(mod("rubies", rubies, SOURCE), mod("appleskin", appleskin, SOURCE),
                new Manifest.Mod("nosource", "No Source", "1.0.0", "nosource.jar", 3, "c".repeat(128), null),
                new Manifest.Mod("dev", "Dev", "1.0.0", null, 0, null, null)));

        ServerProfile.Plan plan = profile.plan(manifest);

        assertEquals(List.of("rubies"), plan.download().keySet().stream().map(Manifest.Mod::id).toList());
        assertEquals(profile.mods().resolve("rubies-1.0.0.jar"), plan.download().values().iterator().next());
        assertEquals(profile.mods().resolve("renamed.jar"), plan.present().get("appleskin"));
        assertEquals(List.of("nosource", "dev"), plan.unavailable().stream().map(Manifest.Mod::id).toList());
        assertEquals(rubies.length, plan.downloadSize());
    }

    @Test
    void aFileOfThePlayersByTheSameNameIsLeftAlone() throws IOException {
        byte[] rubies = modJar("rubies", "*", "");
        ServerProfile profile = ServerProfile.of(game, "play.example.com");
        Files.createDirectories(profile.mods());
        Files.writeString(profile.mods().resolve("rubies-1.0.0.jar"), "the player's own");
        Manifest.Mod mod = mod("rubies", rubies, SOURCE);

        ServerProfile.Plan plan = profile.plan(new Manifest("26.3", "0.1.0", List.of(mod)));

        assertEquals(profile.mods().resolve("rubies-1.0.0-" + mod.sha512().substring(0, 8) + ".jar"), plan.download().get(mod));
    }

    @Test
    void finishingRemovesWhatTheServerDroppedAndKeepsThePlayersFiles() throws IOException {
        byte[] oldRubies = modJar("rubies", "*", ", \"name\": \"Old\"");
        byte[] newRubies = modJar("rubies", "*", "");
        byte[] minimap = modJar("minimap", "client", "");
        ServerProfile profile = ServerProfile.of(game, "play.example.com");
        Files.createDirectories(profile.mods());
        Files.write(profile.mods().resolve("rubies-1.0.0.jar"), oldRubies);
        Files.write(profile.mods().resolve("minimap.jar"), minimap);
        Manifest first = new Manifest("26.3", "0.1.0", List.of(mod("rubies", oldRubies, SOURCE)));
        profile.finish(first, "1".repeat(32), "play.example.com", "Example");
        assertEquals("1".repeat(32), profile.recordedFingerprint());

        // The server updated Rubies: the new jar is downloaded beside the old, which goes once it's done
        Manifest second = new Manifest("26.3", "0.1.0", List.of(new Manifest.Mod("rubies", "rubies", "1.0.0", "rubies-1.0.1.jar",
                newRubies.length, Hashes.sha512(newRubies), SOURCE)));
        ServerProfile.Plan plan = profile.plan(second);
        Files.write(plan.download().values().iterator().next(), newRubies);
        profile.finish(second, "2".repeat(32), "play.example.com", "Example");

        assertFalse(Files.exists(profile.mods().resolve("rubies-1.0.0.jar")));
        assertTrue(Files.exists(profile.mods().resolve("rubies-1.0.1.jar")));
        assertTrue(Files.exists(profile.mods().resolve("minimap.jar")), "the player's own mod stays");
        assertEquals(List.of(), profile.check(second), "a client-only mod of the player's doesn't stop the join");
        String json = Files.readString(profile.folder.resolve("profile.json"));
        assertTrue(json.contains("\"rubies-1.0.1.jar\"") && !json.contains("minimap"), json);
    }

    @Test
    void theCheckNamesWhatWouldStopTheNextLaunch() throws IOException {
        byte[] rubies = modJar("rubies", "*", ", \"depends\": {\"gems\": \">=1.0.0\"}");
        byte[] extra = modJar("extra", "*", "");
        ServerProfile profile = ServerProfile.of(game, "play.example.com");
        Files.createDirectories(profile.mods());
        Files.write(profile.mods().resolve("rubies.jar"), rubies);
        Manifest manifest = new Manifest("26.3", "0.1.0", List.of(mod("rubies", rubies, SOURCE)));

        List<String> missing = profile.check(manifest);
        assertEquals(1, missing.size(), String.valueOf(missing));
        assertTrue(missing.getFirst().contains("\"gems\"") && missing.getFirst().contains("isn't installed"), missing.getFirst());

        Files.write(profile.mods().resolve("rubies.jar"), modJar("rubies", "*", ""));
        Files.write(profile.mods().resolve("extra.jar"), extra);
        List<String> extraMod = profile.check(manifest);
        assertEquals(1, extraMod.size(), String.valueOf(extraMod));
        assertTrue(extraMod.getFirst().contains("runs on both sides, but the server doesn't have it"), extraMod.getFirst());
    }

    @Test
    void aProfileWithNoFileHasNoFingerprint() {
        assertNull(ServerProfile.of(game, "new.example.com").recordedFingerprint());
    }

    static void write(Path file, byte[] bytes) throws IOException {
        Files.createDirectories(file.getParent());
        try (OutputStream out = Files.newOutputStream(file)) {
            out.write(bytes);
        }
    }
}
