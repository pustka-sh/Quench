package sh.pustka.quench.impl.join;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A server's manifest from its mods, with sources from Modrinth's stand-in and the owner's sources.json. */
class ServerManifestTest {
    @TempDir
    Path game;
    private StandIn standIn;

    @BeforeEach
    void startStandIn() throws IOException {
        standIn = new StandIn();
        System.setProperty("quench.modrinth.api", standIn.url("/v2"));
    }

    @AfterEach
    void stopStandIn() {
        standIn.close();
        System.clearProperty("quench.modrinth.api");
    }

    private Path jar(String name, String content) throws IOException {
        Path jar = game.resolve("mods").resolve(name);
        Files.createDirectories(jar.getParent());
        Files.writeString(jar, content);
        return jar;
    }

    private static ServerManifest.ServerMod mod(String id, String environment, Path... paths) {
        return new ServerManifest.ServerMod(id, id.substring(0, 1).toUpperCase() + id.substring(1), "1.0.0", environment, List.of(paths));
    }

    /** Modrinth's stand-in knows one hash: the given one, as appleskin's version. */
    private void modrinthKnows(String hash) {
        standIn.answer("/v2/version_files", body -> {
            JsonObject request = JsonParser.parseString(body).getAsJsonObject();
            assertEquals("sha512", request.get("algorithm").getAsString());
            JsonObject answer = new JsonObject();
            request.getAsJsonArray("hashes").forEach(element -> {
                if (element.getAsString().equals(hash)) {
                    JsonObject version = new JsonObject();
                    version.addProperty("id", "abcd1234");
                    version.addProperty("project_id", "EsAfCjCV");
                    answer.add(hash, version);
                }
            });
            return answer.toString();
        });
    }

    @Test
    void modsForBothSidesAreListedWithTheirSources() throws IOException {
        Path appleskin = jar("appleskin.jar", "appleskin");
        Path rubies = jar("Rubies 1.0.0.jar", "rubies");
        Path tools = jar("tools.jar", "server tools");
        Path dev = Files.createDirectories(game.resolve("dev-classes"));
        modrinthKnows(Hashes.sha512(appleskin));
        String rubiesUrl = standIn.url("/maven/rubies-1.0.0.jar");
        standIn.text("/maven/rubies-1.0.0.jar.sha512", Hashes.sha512(rubies) + "  rubies-1.0.0.jar\n");
        Files.createDirectories(game.resolve("config/quench"));
        Files.writeString(game.resolve("config/quench/sources.json"), "{\"urls\": {\"rubies\": \"" + rubiesUrl + "\"}}");

        ServerManifest.Result result = ServerManifest.build(List.of(mod("appleskin", "*", appleskin), mod("rubies", "*", rubies),
                mod("tools", "server", tools), mod("example", "*", dev)), game, "26.3", "0.1.0", true);

        Manifest manifest = result.manifest();
        assertEquals(List.of("appleskin", "rubies", "example"), manifest.mods().stream().map(Manifest.Mod::id).toList(),
                "the server-only mod is left out");
        assertEquals(new Manifest.Modrinth("EsAfCjCV", "abcd1234"), manifest.mod("appleskin").source());
        assertEquals(new Manifest.Url(rubiesUrl), manifest.mod("rubies").source());
        assertEquals("Rubies_1.0.0.jar", manifest.mod("rubies").file(), "a file name a client accepts");
        assertEquals(Hashes.sha512(rubies), manifest.mod("rubies").sha512());
        assertEquals(6, manifest.mod("rubies").size());
        assertTrue(manifest.mod("example").fromFolders());
        assertEquals(List.of(), result.warnings());
        assertEquals("Players who join need 3 mods from this server (15 B): 1 from Modrinth, 1 from 127.0.0.1, 1 in development", result.summary());
        // What a client reads back is what the server built
        assertEquals(manifest, Manifest.parse(manifest.toJson()));
    }

    @Test
    void modrinthIsAskedOnceAndItsAnswersKept() throws IOException {
        Path appleskin = jar("appleskin.jar", "appleskin");
        Path other = jar("other.jar", "other");
        modrinthKnows(Hashes.sha512(appleskin));
        List<ServerManifest.ServerMod> mods = List.of(mod("appleskin", "*", appleskin), mod("other", "*", other));

        ServerManifest.Result first = ServerManifest.build(mods, game, "26.3", "0.1.0", true);
        assertEquals(List.of("POST /v2/version_files"), standIn.requests);
        assertNull(first.manifest().mod("other").source());
        assertEquals(1, first.warnings().size(), String.valueOf(first.warnings()));
        assertTrue(first.warnings().getFirst().startsWith("Other 1.0.0 has nowhere for players to download it: Modrinth doesn't have this jar"),
                first.warnings().getFirst());
        assertTrue(Files.isRegularFile(game.resolve(".quench/cache/modrinth.json")));

        // The next start knows both answers: the hash Modrinth knew, and the one it didn't, for a day
        ServerManifest.Result second = ServerManifest.build(mods, game, "26.3", "0.1.0", true);
        assertEquals(1, standIn.requests.size(), String.valueOf(standIn.requests));
        assertEquals(first.manifest(), second.manifest());
    }

    @Test
    void anOwnersUrlIsCheckedAgainstItsSha512() throws IOException {
        Path rubies = jar("rubies.jar", "rubies");
        String url = standIn.url("/maven/rubies.jar");
        standIn.text("/maven/rubies.jar.sha512", "c".repeat(128));
        Files.createDirectories(game.resolve("config/quench"));
        Files.writeString(game.resolve("config/quench/sources.json"), "{\"modrinth\": false, \"urls\": {\"rubies\": \"" + url + "\", \"gone\": \"" + url + "\"}}");

        ServerManifest.Result result = ServerManifest.build(List.of(mod("rubies", "*", rubies)), game, "26.3", "0.1.0", true);

        assertEquals(new Manifest.Url(url), result.manifest().mod("rubies").source(), "still listed, so players see why it fails");
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.contains("doesn't match the jar in mods/")), String.valueOf(result.warnings()));
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.contains("has a URL for gone")), String.valueOf(result.warnings()));
        assertEquals(List.of("GET /maven/rubies.jar.sha512"), standIn.requests, "Modrinth isn't asked when the owner turns it off");
    }

    @Test
    void withoutTheNetworkOnlyWhatWasKnownCounts() throws IOException {
        Path appleskin = jar("appleskin.jar", "appleskin");
        modrinthKnows(Hashes.sha512(appleskin));

        ServerManifest.Result result = ServerManifest.build(List.of(mod("appleskin", "*", appleskin)), game, "26.3", "0.1.0", false);

        assertEquals(List.of(), standIn.requests);
        assertNull(result.manifest().mod("appleskin").source());
    }

    @Test
    void anUnreachableModrinthIsAWarningNotAFailure() throws IOException {
        Path appleskin = jar("appleskin.jar", "appleskin");
        // The stand-in answers 404 for the lookup

        ServerManifest.Result result = ServerManifest.build(List.of(mod("appleskin", "*", appleskin)), game, "26.3", "0.1.0", true);

        assertNull(result.manifest().mod("appleskin").source());
        assertTrue(result.warnings().getFirst().startsWith("Couldn't look this server's mods up on Modrinth"), result.warnings().getFirst());
    }

    @Test
    void aServerWithNoModsForClientsSaysSo() {
        ServerManifest.Result result = ServerManifest.build(List.of(), game, "26.3", "0.1.0", true);
        assertEquals(List.of(), result.manifest().mods());
        assertEquals("No mods run on both sides, so any player can join, as on a vanilla server", result.summary());
    }

    @Test
    void sourcesJsonProblemsAreWarningsAndTheRestCounts() throws IOException {
        Path file = game.resolve("sources.json");
        Files.writeString(file, "{\"modrinth\": \"yes\", \"urls\": {\"a\": \"http://example.com/a.jar\", \"b\": 3, \"c\": \"https://example.com/c.jar\"}, \"extra\": 1}",
                StandardCharsets.UTF_8);
        List<String> warnings = new ArrayList<>();

        ServerSources sources = ServerSources.load(file, warnings);

        assertTrue(sources.modrinth());
        assertEquals(List.of("c"), List.copyOf(sources.urls().keySet()));
        assertEquals(4, warnings.size(), String.valueOf(warnings));
        assertEquals(ServerSources.defaults(), ServerSources.load(game.resolve("missing.json"), warnings));
    }

    @Test
    void fileNamesAreMadePlainAndUnique() {
        java.util.Set<String> taken = new java.util.HashSet<>();
        assertEquals("Rubies_1.0.0.jar", ServerManifest.fileName("Rubies 1.0.0.jar", "d".repeat(128), taken));
        assertEquals("Rubies_1.0.0-dddddddd.jar", ServerManifest.fileName("Rubies 1.0.0.JAR", "d".repeat(128), taken));
        assertEquals("mod_hidden.jar", ServerManifest.fileName("_hidden.jar", "e".repeat(128), taken));
    }
}
