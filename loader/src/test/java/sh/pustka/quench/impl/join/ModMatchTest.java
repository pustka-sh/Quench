package sh.pustka.quench.impl.join;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import sh.pustka.quench.impl.Mods;

/** Whether a game's mods let it join a server as it is. */
class ModMatchTest {
    @TempDir
    Path folder;

    private Mods.LoadedMod loaded(String id, String environment, Path... paths) {
        return new Mods.LoadedMod(id, id, "1.0.0", Map.of(), List.of(paths), List.of(), List.of(), List.of(), environment);
    }

    private static String hash(Path jar) {
        try {
            return Files.isRegularFile(jar) ? Hashes.sha512(jar) : null;
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private Path jar(String name, String content) throws IOException {
        return Files.writeString(folder.resolve(name), content);
    }

    private static Manifest.Mod wanted(String id, Path jar) throws IOException {
        return new Manifest.Mod(id, id, "1.0.0", id + ".jar", Files.size(jar), Hashes.sha512(jar), null);
    }

    @Test
    void theSameModsForBothSidesMatch() throws IOException {
        Path rubies = jar("rubies.jar", "rubies");
        Manifest manifest = new Manifest("26.3", "0.1.0", List.of(wanted("rubies", rubies)));
        Path minimap = jar("minimap.jar", "minimap");

        assertNull(ModMatch.mismatch(manifest, List.of(loaded("rubies", "*", rubies), loaded("minimap", "client", minimap)), ModMatchTest::hash),
                "a client-only mod doesn't count");
    }

    @Test
    void aMissingDifferentOrExtraModDoesnt() throws IOException {
        Path rubies = jar("rubies.jar", "rubies");
        Path otherRubies = jar("rubies-other.jar", "other rubies");
        Path extra = jar("extra.jar", "extra");
        Manifest manifest = new Manifest("26.3", "0.1.0", List.of(wanted("rubies", rubies)));

        assertEquals("The server runs rubies 1.0.0, which this game doesn't", ModMatch.mismatch(manifest, List.of(), ModMatchTest::hash));
        assertEquals("This game's rubies 1.0.0 isn't the server's 1.0.0",
                ModMatch.mismatch(manifest, List.of(loaded("rubies", "*", otherRubies)), ModMatchTest::hash));
        assertEquals("This game runs extra, which the server doesn't",
                ModMatch.mismatch(manifest, List.of(loaded("rubies", "*", rubies), loaded("extra", "*", extra)), ModMatchTest::hash));
        assertEquals("The server runs rubies 1.0.0, which this game doesn't, and 1 other mod differs",
                ModMatch.mismatch(manifest, List.of(loaded("extra", "*", extra)), ModMatchTest::hash));
    }

    @Test
    void aServerWithNoModsForClientsMatchesAnyGame() throws IOException {
        Path extra = jar("extra.jar", "extra");
        assertNull(ModMatch.mismatch(new Manifest("26.3", "0.1.0", List.of()), List.of(loaded("extra", "*", extra)), ModMatchTest::hash));
    }

    @Test
    void aModInDevelopmentMatchesByVersion() throws IOException {
        Path classes = Files.createDirectories(folder.resolve("classes"));
        Manifest manifest = new Manifest("26.3", "0.1.0", List.of(new Manifest.Mod("example", "example", "1.0.0", null, 0, null, null)));

        assertNull(ModMatch.mismatch(manifest, List.of(loaded("example", "*", classes)), ModMatchTest::hash));
    }
}
