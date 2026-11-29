package sh.pustka.quench.launch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import sh.pustka.quench.launch.mod.ModLoadingException;

/** Where the launch reads mods from, with and without a server's profile. */
class ProfileRootTest {
    private final Path game = Path.of("game").toAbsolutePath();

    @AfterEach
    void noProfile() {
        System.clearProperty("quench.profile");
    }

    @Test
    void withoutAProfileTheGameDirectorysModsLoad() throws ModLoadingException {
        assertEquals(game, Launch.modsRoot(game));
    }

    @Test
    void aProfileIsAFolderInQuenchServers() throws ModLoadingException {
        System.setProperty("quench.profile", "play.example.com");
        assertEquals(game.resolve("quench").resolve("servers").resolve("play.example.com"), Launch.modsRoot(game));
    }

    @Test
    void aProfileCantLeaveThatFolder() {
        for (String bad : new String[] {"../mods", "a/b", "a\\b", "..", "Play.Example.com", ".hidden"}) {
            System.setProperty("quench.profile", bad);
            assertThrows(ModLoadingException.class, () -> Launch.modsRoot(game), bad);
        }
    }
}
