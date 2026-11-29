package sh.pustka.quench.impl.join;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Downloads, each checked against the server's SHA-512 and its source's, from stand-ins for Modrinth and another host. */
class DownloadsTest {
    private static final byte[] JAR = "the real jar".getBytes(StandardCharsets.UTF_8);
    private static final String SHA512 = Hashes.sha512(JAR);
    @TempDir
    Path folder;
    private StandIn standIn;
    private TrustedSources trust;
    private final AtomicLong received = new AtomicLong();
    private final Downloads.Progress progress = new Downloads.Progress() {
        @Override
        public void received(long bytes) {
            received.addAndGet(bytes);
        }

        @Override
        public boolean cancelled() {
            return false;
        }
    };

    @BeforeEach
    void start() throws IOException {
        standIn = new StandIn();
        System.setProperty("quench.modrinth.api", standIn.url("/v2"));
        trust = TrustedSources.load(folder.resolve("trusted-sources.json"));
    }

    @AfterEach
    void stop() {
        standIn.close();
        System.clearProperty("quench.modrinth.api");
    }

    /** Modrinth's version abcd1234 of project EsAfCjCV, with one file at the given URL and hash. */
    private void modrinthVersion(String url, String sha512, long size) {
        JsonObject version = new JsonObject();
        version.addProperty("id", "abcd1234");
        version.addProperty("project_id", "EsAfCjCV");
        JsonArray files = new JsonArray();
        JsonObject file = new JsonObject();
        JsonObject hashes = new JsonObject();
        hashes.addProperty("sha512", sha512);
        hashes.addProperty("sha1", "0".repeat(40));
        file.add("hashes", hashes);
        file.addProperty("url", url);
        file.addProperty("size", size);
        file.addProperty("primary", true);
        files.add(file);
        version.add("files", files);
        standIn.text("/v2/version/abcd1234", version.toString());
    }

    private static Manifest.Mod fromModrinth(String sha512, long size) {
        return new Manifest.Mod("appleskin", "AppleSkin", "3.0.6", "appleskin.jar", size, sha512, new Manifest.Modrinth("EsAfCjCV", "abcd1234"));
    }

    private Manifest.Mod fromHost(String sha512) {
        return new Manifest.Mod("rubies", "Rubies", "1.0.0", "rubies.jar", JAR.length, sha512, new Manifest.Url(standIn.url("/maven/rubies.jar")));
    }

    @Test
    void aModrinthFileIsDownloadedFromWhereModrinthSays() throws IOException {
        standIn.bytes("/cdn/appleskin.jar", JAR);
        modrinthVersion(standIn.url("/cdn/appleskin.jar"), SHA512, JAR.length);
        Path target = folder.resolve("mods/appleskin.jar");

        Downloads.download(fromModrinth(SHA512, JAR.length), trust, target, progress);

        assertArrayEquals(JAR, Files.readAllBytes(target));
        assertEquals(JAR.length, received.get());
        assertEquals(List.of("GET /v2/version/abcd1234", "GET /cdn/appleskin.jar"), standIn.requests);
    }

    @Test
    void aFileThatIsntTheServersIsntKept() throws IOException {
        byte[] other = "another jar!".getBytes(StandardCharsets.UTF_8);
        standIn.bytes("/cdn/appleskin.jar", other);
        // Modrinth lists the file under the server's hash, but sends other bytes
        modrinthVersion(standIn.url("/cdn/appleskin.jar"), SHA512, JAR.length);
        Path target = folder.resolve("mods/appleskin.jar");

        Downloads.DownloadException e = assertThrows(Downloads.DownloadException.class,
                () -> Downloads.download(fromModrinth(SHA512, JAR.length), trust, target, progress));

        assertTrue(e.getMessage().contains("doesn't match the server's SHA-512"), e.getMessage());
        assertFalse(Files.exists(target));
        assertFalse(Files.exists(target.resolveSibling("appleskin.jar.part")));
    }

    @Test
    void aServerHashModrinthDoesntPublishStopsTheDownload() {
        modrinthVersion(standIn.url("/cdn/appleskin.jar"), "f".repeat(128), JAR.length);

        Downloads.DownloadException e = assertThrows(Downloads.DownloadException.class,
                () -> Downloads.download(fromModrinth(SHA512, JAR.length), trust, folder.resolve("a.jar"), progress));

        assertTrue(e.getMessage().contains("has no file with the SHA-512 the server gives"), e.getMessage());
        assertEquals(List.of("GET /v2/version/abcd1234"), standIn.requests, "nothing is downloaded");
    }

    @Test
    void aModrinthUrlOutsideModrinthIsRefused() {
        modrinthVersion("https://downloads.example.com/appleskin.jar", SHA512, JAR.length);

        Downloads.DownloadException e = assertThrows(Downloads.DownloadException.class,
                () -> Downloads.download(fromModrinth(SHA512, JAR.length), trust, folder.resolve("a.jar"), progress));

        assertTrue(e.getMessage().contains("outside its own hosts"), e.getMessage());
    }

    @Test
    void moreBytesThanTheServerSaysStopTheDownload() {
        standIn.bytes("/cdn/appleskin.jar", "the real jar, and then some".getBytes(StandardCharsets.UTF_8));
        modrinthVersion(standIn.url("/cdn/appleskin.jar"), SHA512, -1);

        Downloads.DownloadException e = assertThrows(Downloads.DownloadException.class,
                () -> Downloads.download(fromModrinth(SHA512, JAR.length), trust, folder.resolve("a.jar"), progress));

        assertTrue(e.getMessage().contains("sent more of AppleSkin 3.0.6 than the server's"), e.getMessage());
    }

    @Test
    void anotherHostMustBeTrustedFirst() throws IOException {
        standIn.bytes("/maven/rubies.jar", JAR);
        standIn.text("/maven/rubies.jar.sha512", SHA512);
        Path target = folder.resolve("mods/rubies.jar");

        Downloads.DownloadException refused = assertThrows(Downloads.DownloadException.class,
                () -> Downloads.download(fromHost(SHA512), trust, target, progress));
        assertTrue(refused.getMessage().contains("which you haven't trusted"), refused.getMessage());
        assertEquals(List.of(), standIn.requests);

        trust.trust("127.0.0.1");
        Downloads.download(fromHost(SHA512), trust, target, progress);
        assertArrayEquals(JAR, Files.readAllBytes(target));
        assertEquals(List.of("GET /maven/rubies.jar.sha512", "GET /maven/rubies.jar"), standIn.requests);
        // Kept for the next game
        assertTrue(TrustedSources.load(folder.resolve("trusted-sources.json")).trusts("127.0.0.1"));
    }

    @Test
    void anotherHostMustPublishAMatchingSha512() throws IOException {
        trust.trust("127.0.0.1");
        standIn.bytes("/maven/rubies.jar", JAR);

        Downloads.DownloadException missing = assertThrows(Downloads.DownloadException.class,
                () -> Downloads.download(fromHost(SHA512), trust, folder.resolve("r.jar"), progress));
        assertTrue(missing.getMessage().contains("Couldn't get the SHA-512 127.0.0.1 publishes"), missing.getMessage());

        standIn.text("/maven/rubies.jar.sha512", "c".repeat(128));
        Downloads.DownloadException differs = assertThrows(Downloads.DownloadException.class,
                () -> Downloads.download(fromHost(SHA512), trust, folder.resolve("r.jar"), progress));
        assertTrue(differs.getMessage().contains("doesn't match the server's, so it isn't downloaded"), differs.getMessage());
        assertFalse(standIn.requests.contains("GET /maven/rubies.jar"));
    }

    @Test
    void aModWithoutASourceCantBeDownloaded() {
        Manifest.Mod mod = new Manifest.Mod("rubies", "Rubies", "1.0.0", "rubies.jar", 1, SHA512, null);
        Downloads.DownloadException e = assertThrows(Downloads.DownloadException.class,
                () -> Downloads.download(mod, trust, folder.resolve("r.jar"), progress));
        assertTrue(e.getMessage().contains("names nowhere to download"), e.getMessage());
    }

    @Test
    void theHostsTrustedAreTheOnesTicked() throws IOException {
        Path file = folder.resolve("quench/trusted-sources.json");
        TrustedSources sources = TrustedSources.load(file);
        assertFalse(sources.trusts("maven.pustka.sh"));
        sources.trust("Maven.Pustka.sh");
        assertTrue(TrustedSources.load(file).trusts("maven.pustka.sh"));
        assertTrue(Files.readString(file).contains("\"maven.pustka.sh\""));
        Files.writeString(file, "not json");
        assertFalse(TrustedSources.load(file).trusts("maven.pustka.sh"), "an unreadable list trusts nothing");
    }
}
