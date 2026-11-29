package sh.pustka.quench.impl.join;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

/** The manifest as a server writes it and a client reads it, and what a client refuses from a server. */
class ManifestTest {
    static final String HASH_A = "a".repeat(128);
    static final String HASH_B = "b".repeat(128);

    static Manifest example() {
        return new Manifest("26.3", "0.1.0", List.of(
                new Manifest.Mod("rubies", "Rubies", "1.0.0", "rubies-1.0.0.jar", 1234, HASH_A, new Manifest.Url("https://maven.example.com/rubies-1.0.0.jar")),
                new Manifest.Mod("appleskin", "AppleSkin", "3.0.6", "appleskin.jar", 567, HASH_B, new Manifest.Modrinth("EsAfCjCV", "abcd1234")),
                new Manifest.Mod("example", "Example Mod", "1.0.0", null, 0, null, null)));
    }

    @Test
    void aManifestReadsBackAsItWasWritten() {
        Manifest manifest = example();
        assertEquals(manifest, Manifest.parse(manifest.toJson()));
        assertEquals(1801, manifest.totalSize());
        assertTrue(manifest.mod("example").fromFolders());
    }

    @Test
    void theJsonIsCompactWithItsFieldsInOrder() {
        String json = example().toJson();
        assertTrue(json.startsWith("{\"format\":1,\"minecraft\":\"26.3\",\"quench\":\"0.1.0\",\"mods\":[{\"id\":\"rubies\",\"name\":\"Rubies\","
                + "\"version\":\"1.0.0\",\"file\":\"rubies-1.0.0.jar\",\"size\":1234,\"sha512\":\"" + HASH_A + "\",\"url\":"), json);
        // A mod in development has no file to describe
        assertTrue(json.endsWith("{\"id\":\"example\",\"name\":\"Example Mod\",\"version\":\"1.0.0\"}]}"), json);
    }

    @Test
    void theFingerprintIsOfTheBytesSent() {
        byte[] json = example().toBytes();
        String fingerprint = Hashes.fingerprint(json);
        assertEquals(32, fingerprint.length());
        assertEquals(fingerprint, Hashes.fingerprint(example().toJson().getBytes(StandardCharsets.UTF_8)));
        assertTrue(!fingerprint.equals(Hashes.fingerprint(new Manifest("26.3", "0.1.0", List.of()).toBytes())));
    }

    @Test
    void unknownFieldsFromANewerServerAreSkipped() {
        String json = "{\"format\":1,\"minecraft\":\"26.3\",\"quench\":\"0.2.0\",\"later\":true,\"mods\":[{\"id\":\"rubies\",\"name\":\"Rubies\","
                + "\"version\":\"1.0.0\",\"file\":\"rubies.jar\",\"size\":1,\"sha512\":\"" + HASH_A + "\",\"signature\":\"x\"}]}";
        Manifest manifest = Manifest.parse(json);
        assertNull(manifest.mod("rubies").source());
    }

    @Test
    void aClientRefusesWhatItShouldNotActOn() {
        assertRefused("format 2", "\"format\":2", "\"format\":1");
        assertRefused("a file name with folders", "\"file\":\"../evil.jar\"", "\"file\":\"rubies-1.0.0.jar\"");
        assertRefused("a file that isn't a jar", "\"file\":\"rubies.exe\"", "\"file\":\"rubies-1.0.0.jar\"");
        assertRefused("plain HTTP to another host", "\"url\":\"http://maven.example.com/rubies-1.0.0.jar\"",
                "\"url\":\"https://maven.example.com/rubies-1.0.0.jar\"");
        assertRefused("a URL with a password", "\"url\":\"https://user:pw@maven.example.com/rubies-1.0.0.jar\"",
                "\"url\":\"https://maven.example.com/rubies-1.0.0.jar\"");
        assertRefused("an upper-case id", "\"id\":\"Rubies\"", "\"id\":\"rubies\"");
        assertRefused("a short hash", "\"sha512\":\"" + HASH_A.substring(1) + "\"", "\"sha512\":\"" + HASH_A + "\"");
        assertRefused("a negative size", "\"size\":-1", "\"size\":1234");
        assertRefused("a size past 1 GiB", "\"size\":" + (Manifest.MAX_FILE_SIZE + 1), "\"size\":1234");
        assertRefused("a fractional size", "\"size\":12.5", "\"size\":1234");
        assertRefused("the same id twice", "\"id\":\"appleskin\",\"name\":\"AppleSkin\"", "\"id\":\"rubies\",\"name\":\"Rubies\"");
        assertThrows(IllegalArgumentException.class, () -> Manifest.parse("[]"));
        assertThrows(IllegalArgumentException.class, () -> Manifest.parse("{not json"));
    }

    /** Puts {@code bad} where the example's JSON has {@code good}, once, and expects the parse to fail. */
    private static void assertRefused(String what, String bad, String good) {
        String json = example().toJson();
        assertTrue(json.contains(good), what + ": the example has no " + good);
        String changed = json.replaceFirst(java.util.regex.Pattern.quote(good), java.util.regex.Matcher.quoteReplacement(bad));
        assertThrows(IllegalArgumentException.class, () -> Manifest.parse(changed), what);
    }

    @Test
    void onlyTheirOwnMachineMayUsePlainHttp() {
        assertNull(Manifest.urlProblem("https://maven.example.com/a.jar"));
        assertNull(Manifest.urlProblem("http://127.0.0.1:8080/a.jar"));
        assertNull(Manifest.urlProblem("http://localhost/a.jar"));
        assertNull(Manifest.urlProblem("http://[::1]:8080/a.jar"));
        assertEquals("isn't HTTPS", Manifest.urlProblem("http://192.168.1.2/a.jar"));
        assertEquals("isn't HTTPS", Manifest.urlProblem("ftp://maven.example.com/a.jar"));
        assertEquals("names no host", Manifest.urlProblem("https:///a.jar"));
    }

    @Test
    void sizesReadAsPlayersExpect() {
        assertEquals("640 B", Sizes.format(640));
        assertEquals("1.5 KB", Sizes.format(1536));
        assertEquals("12 KB", Sizes.format(12 * 1024 + 100));
        assertEquals("2.1 MB", Sizes.format(2_200_000));
        assertEquals("1.0 GB", Sizes.format(1L << 30));
    }
}
