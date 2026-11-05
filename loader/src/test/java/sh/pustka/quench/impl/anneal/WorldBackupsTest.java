package sh.pustka.quench.impl.anneal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.ToLongFunction;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorldBackupsTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 4, 10, 0, 0);
    private static final ToLongFunction<Path> PLENTY_OF_SPACE = folder -> Long.MAX_VALUE;
    private static final Map<String, String> EXAMPLE_MOD = Map.of("examplemod", "1.0.0");

    @TempDir
    Path saves;
    private Path folder;
    private Path backups;

    @BeforeEach
    void createWorld() throws IOException {
        folder = Files.createDirectories(saves.resolve("world"));
        backups = saves.resolve("backups");
        Files.writeString(folder.resolve("level.dat"), "level");
        Files.writeString(Files.createDirectories(folder.resolve("region")).resolve("r.0.0.mca"), "chunks");
        Files.writeString(folder.resolve("session.lock"), "lock");
    }

    private WorldBackups.World world() {
        return new WorldBackups.World(folder, "world", backups);
    }

    @Test
    void worldsFirstOpenedWithModsAreBackedUpWithoutTheirLock() throws IOException {
        WorldBackups.Change change = WorldBackups.check(world(), EXAMPLE_MOD, NOW, PLENTY_OF_SPACE);

        assertEquals("1 mod added", change.description());
        assertEquals(backups.resolve("world_2026-11-04_10-00-00_before-mod-change.zip"), change.backup());
        assertEquals(Set.of("world/level.dat", "world/region/r.0.0.mca"), entries(change.backup()));
        assertEquals("1.0.0", JsonParser.parseString(Files.readString(folder.resolve("quench/mods.json")))
                .getAsJsonObject().getAsJsonObject("mods").get("examplemod").getAsString());
    }

    @Test
    void theSameModsNeedNoBackup() throws IOException {
        WorldBackups.check(world(), EXAMPLE_MOD, NOW, PLENTY_OF_SPACE);

        assertNull(WorldBackups.check(world(), EXAMPLE_MOD, NOW.plusMinutes(1), PLENTY_OF_SPACE));
        assertEquals(1, backupNames().size());
    }

    @Test
    void removingAModBacksUpAgain() throws IOException {
        WorldBackups.check(world(), EXAMPLE_MOD, NOW, PLENTY_OF_SPACE);

        WorldBackups.Change change = WorldBackups.check(world(), Map.of(), NOW.plusMinutes(1), PLENTY_OF_SPACE);

        assertEquals("1 mod removed", change.description());
        assertEquals(2, backupNames().size());
    }

    /** Minecraft writes level.dat before a new world first loads, and nothing else. */
    @Test
    void newWorldsHaveNothingToBackUpButTheirModsAreRecorded() throws IOException {
        Files.delete(folder.resolve("region/r.0.0.mca"));
        Files.writeString(folder.resolve("level.dat_old"), "level");

        assertNull(WorldBackups.check(world(), EXAMPLE_MOD, NOW, PLENTY_OF_SPACE));
        assertFalse(Files.exists(backups));

        // Once it has chunks, removing the mod is noticed
        Files.writeString(folder.resolve("region/r.0.0.mca"), "chunks");
        assertEquals("1 mod removed", WorldBackups.check(world(), Map.of(), NOW, PLENTY_OF_SPACE).description());
    }

    @Test
    void describesEveryKindOfChange() {
        assertEquals("1 mod added, 2 removed, 1 updated",
                WorldBackups.describe(Map.of("a", "1", "b", "1", "c", "1"), Map.of("a", "2", "d", "1")));
        assertEquals("2 mods removed", WorldBackups.describe(Map.of("a", "1", "b", "1"), Map.of()));
        assertEquals("1 mod updated", WorldBackups.describe(Map.of("a", "1"), Map.of("a", "2")));
    }

    @Test
    void keepsTheNewestBackupsOfThisWorldAndNoneOfAnyoneElses() throws IOException {
        Files.createDirectories(backups);
        for (int day = 1; day <= 6; day++) {
            Files.writeString(backups.resolve("world_2026-10-0" + day + "_12-00-00" + WorldBackups.SUFFIX), "old");
        }
        // Another world whose name starts with this one's, and vanilla's own "Make Backup" zip
        Path otherWorlds = Files.writeString(backups.resolve("world_2_2026-10-01_12-00-00" + WorldBackups.SUFFIX), "other");
        Path vanillas = Files.writeString(backups.resolve("2026-10-01_12-00-00_world.zip"), "vanilla");

        WorldBackups.Change change = WorldBackups.check(world(), EXAMPLE_MOD, NOW, PLENTY_OF_SPACE);

        Set<String> expected = new TreeSet<>(Set.of(change.backup().getFileName().toString(), otherWorlds.getFileName().toString(),
                vanillas.getFileName().toString()));
        for (int day = 3; day <= 6; day++) {
            expected.add("world_2026-10-0" + day + "_12-00-00" + WorldBackups.SUFFIX);
        }
        assertEquals(expected, backupNames());
        assertEquals(WorldBackups.KEEP, Collections.frequency(backupNames().stream().map(n -> n.startsWith("world_2026-")).toList(), true));
    }

    @Test
    void onANearlyFullDiskTheOldestBackupsMakeRoom() throws IOException {
        Files.createDirectories(backups);
        Path oldest = Files.write(backups.resolve("world_2026-10-01_12-00-00" + WorldBackups.SUFFIX), new byte[1000]);
        Path older = Files.write(backups.resolve("world_2026-10-02_12-00-00" + WorldBackups.SUFFIX), new byte[1000]);
        // 500 bytes short, which deleting the oldest backup covers
        long free = WorldBackups.FREE_SPACE_FLOOR + worldSize() - 500;

        WorldBackups.Change change = WorldBackups.check(world(), EXAMPLE_MOD, NOW, folder -> free);

        assertNotNull(change.backup());
        assertFalse(Files.exists(oldest));
        assertTrue(Files.exists(older));
    }

    @Test
    void withoutEnoughRoomNothingIsBackedUpOrDeleted() throws IOException {
        Files.createDirectories(backups);
        Path old = Files.write(backups.resolve("world_2026-10-01_12-00-00" + WorldBackups.SUFFIX), new byte[1000]);

        WorldBackups.Change change = WorldBackups.check(world(), EXAMPLE_MOD, NOW, folder -> 0L);

        assertNull(change.backup());
        assertEquals("there isn't enough disk space", change.problem());
        assertTrue(Files.exists(old));
        assertEquals(Set.of(old.getFileName().toString()), backupNames());
    }

    private long worldSize() throws IOException {
        try (Stream<Path> files = Files.walk(folder)) {
            long size = 0;
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                size += Files.size(file);
            }
            return size;
        }
    }

    private Set<String> backupNames() throws IOException {
        try (Stream<Path> files = Files.list(backups)) {
            return new TreeSet<>(files.map(file -> file.getFileName().toString()).toList());
        }
    }

    private static Set<String> entries(Path zip) throws IOException {
        try (ZipFile file = new ZipFile(zip.toFile())) {
            return new TreeSet<>(file.stream().map(ZipEntry::getName).toList());
        }
    }
}
