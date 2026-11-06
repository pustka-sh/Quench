package sh.pustka.quench.launch.mod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModDiscoveryTest {
    @TempDir
    Path game;
    Path mods;
    Path index;

    @BeforeEach
    void folders() throws IOException {
        mods = Files.createDirectories(game.resolve("mods"));
        index = game.resolve(".quench/cache/mod-index.json");
    }

    @Test
    void jarsTheIndexKnowsArentOpenedAgain() throws Exception {
        modJar("alpha", "1.0.0");
        Path beta = modJar("beta", "1.0.0");
        assertEquals(List.of("alpha", "beta"), ids(ModDiscovery.discover(game, null, index)));
        assertTrue(Files.isRegularFile(index));

        // Same size and modification time, but no longer a jar: opening it now would fail
        scramble(beta);

        assertEquals(List.of("alpha", "beta"), ids(ModDiscovery.discover(game, null, index)));
    }

    @Test
    void aChangedJarIsReadAgain() throws Exception {
        Path alpha = modJar("alpha", "1.0.0");
        ModDiscovery.discover(game, null, index);

        jar(alpha, metadata("alpha", "2.0.0"));
        Files.setLastModifiedTime(alpha, FileTime.fromMillis(Files.getLastModifiedTime(alpha).toMillis() + 2000));

        assertEquals("2.0.0", ModDiscovery.discover(game, null, index).getFirst().metadata().version().toString());
    }

    @Test
    void aJarWithoutMetadataIsRememberedToo() throws Exception {
        modJar("alpha", "1.0.0");
        Path library = jar(mods.resolve("some-library.jar"), null);
        assertEquals(List.of("alpha"), ids(ModDiscovery.discover(game, null, index)));

        scramble(library);

        assertEquals(List.of("alpha"), ids(ModDiscovery.discover(game, null, index)));
    }

    @Test
    void jarsThatAreGoneLeaveTheIndex() throws Exception {
        modJar("alpha", "1.0.0");
        Path beta = modJar("beta", "1.0.0");
        ModDiscovery.discover(game, null, index);
        assertTrue(Files.readString(index).contains("beta.jar"));

        Files.delete(beta);
        ModDiscovery.discover(game, null, index);

        assertFalse(Files.readString(index).contains("beta.jar"));
        assertTrue(Files.readString(index).contains("alpha.jar"));
    }

    @Test
    void aBrokenOrOutdatedIndexIsRebuilt() throws Exception {
        Path alpha = modJar("alpha", "1.0.0");
        Files.createDirectories(index.getParent());
        for (String broken : List.of("not json", "{\"version\": 999, \"jars\": {}}", "{\"version\": 1, \"jars\": {\"alpha.jar\": {}}}")) {
            Files.writeString(index, broken);

            assertEquals(List.of("alpha"), ids(ModDiscovery.discover(game, null, index)), broken);
            scramble(alpha);
            assertEquals(List.of("alpha"), ids(ModDiscovery.discover(game, null, index)), "rebuilt from " + broken);
            alpha = modJar("alpha", "1.0.0");
        }
    }

    @Test
    void withoutTheIndexEveryJarIsRead() throws Exception {
        Path alpha = modJar("alpha", "1.0.0");
        ModDiscovery.discover(game, null, index);
        scramble(alpha);

        ModLoadingException e = assertThrows(ModLoadingException.class, () -> ModDiscovery.discover(game, null, null));

        assertTrue(e.problems().getFirst().startsWith("alpha.jar can't be read"), e.problems().toString());
    }

    @Test
    void manyJarsReadInParallelComeBackInOrder() throws Exception {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            ids.add(String.format("mod%02d", i));
        }
        List<String> shuffled = new ArrayList<>(ids);
        Collections.shuffle(shuffled, new java.util.Random(7));
        for (String id : shuffled) {
            modJar(id, "1.0.0");
        }

        assertEquals(ids, ids(ModDiscovery.discover(game, null, index)));
        assertEquals(ids, ids(ModDiscovery.discover(game, null, index)), "the same from the index");
    }

    @Test
    void onlyJarFilesAreMods() throws Exception {
        modJar("alpha", "1.0.0");
        jar(mods.resolve("UPPER.JAR"), metadata("upper", "1.0.0"));
        // Turned off from the crash window
        jar(mods.resolve("beta.jar.disabled"), metadata("beta", "1.0.0"));
        Files.writeString(mods.resolve("notes.txt"), "not a mod");
        Files.createDirectories(mods.resolve("folder.jar"));

        assertEquals(List.of("upper", "alpha"), ids(ModDiscovery.discover(game, null, index)));
        assertEquals(List.of("upper", "alpha"), ids(ModDiscovery.discover(game, null, null)), "without the index");
    }

    @Test
    void aBrokenModIsReportedEveryLaunch() throws Exception {
        jar(mods.resolve("broken.jar"), "{\"schema\": 1, \"id\": \"Bad Id\", \"version\": \"1.0.0\"}");

        for (int launch = 0; launch < 2; launch++) {
            ModLoadingException e = assertThrows(ModLoadingException.class, () -> ModDiscovery.discover(game, null, index));
            assertTrue(e.problems().toString().contains("broken.jar"), e.problems().toString());
        }
    }

    private Path modJar(String id, String version) throws IOException {
        return jar(mods.resolve(id + ".jar"), metadata(id, version));
    }

    private static String metadata(String id, String version) {
        return "{\"schema\": 1, \"id\": \"" + id + "\", \"version\": \"" + version + "\"}";
    }

    /** Writes a jar holding a quench.mod.json, or with null, holding only a class. */
    private static Path jar(Path jar, String metadata) throws IOException {
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new ZipEntry(metadata == null ? "com/example/Library.class" : ModMetadata.FILE));
            out.write((metadata == null ? "not really a class" : metadata).getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        return jar;
    }

    /** Overwrites a jar with zeros, keeping its size and modification time, so only the index can say what it was. */
    private static void scramble(Path jar) throws IOException {
        FileTime modified = Files.getLastModifiedTime(jar);
        Files.write(jar, new byte[(int) Files.size(jar)]);
        Files.setLastModifiedTime(jar, modified);
    }

    private static List<String> ids(List<ModCandidate> mods) {
        return mods.stream().map(mod -> mod.metadata().id()).toList();
    }
}
