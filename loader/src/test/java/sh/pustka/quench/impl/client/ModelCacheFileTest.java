package sh.pustka.quench.impl.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModelCacheFileTest {
    @TempDir
    Path folder;

    @Test
    void stringsAndSectionsComeBackAsTheyWereWritten() throws IOException {
        ModelCacheFile.Strings strings = new ModelCacheFile.Strings();
        int stone = strings.id("minecraft:block/stone");
        int other = strings.id("modid:block/größe");
        assertEquals(stone, strings.id("minecraft:block/stone"), "a string is written once");
        Path file = folder.resolve("models-abc.models");
        ModelCacheFile.write(file, "key", strings, Map.of(
                ModelCacheFile.Section.MODELS, new ModelCacheFile.Out().writeInt(stone).writeInt(other).toByteArray(),
                ModelCacheFile.Section.GROUPS, new ModelCacheFile.Out().writeLong(Long.MIN_VALUE).writeFloat(0.25F).writeByte(-1).toByteArray()));

        ModelCacheFile.Contents read = ModelCacheFile.read(file, "key");

        assertArrayEquals(new String[] {"minecraft:block/stone", "modid:block/größe"}, read.strings());
        ByteBuffer models = read.section(ModelCacheFile.Section.MODELS);
        assertEquals(stone, models.getInt());
        assertEquals(other, models.getInt());
        assertFalse(models.hasRemaining());
        ByteBuffer groups = read.section(ModelCacheFile.Section.GROUPS);
        assertEquals(Long.MIN_VALUE, groups.getLong());
        assertEquals(0.25F, groups.getFloat());
        assertEquals(-1, groups.get());
        assertFalse(read.section(ModelCacheFile.Section.GEOMETRY).hasRemaining(), "a section that wasn't written is empty");
        try (var leftovers = Files.list(folder)) {
            assertEquals(List.of(file), leftovers.toList(), "no temporary files left behind");
        }
    }

    @Test
    void eachSectionIsReadOnItsOwn() throws IOException {
        Path file = folder.resolve("entry.models");
        ModelCacheFile.write(file, "key", new ModelCacheFile.Strings(), Map.of(
                ModelCacheFile.Section.GEOMETRY, new ModelCacheFile.Out().writeInt(1).writeInt(2).toByteArray(),
                ModelCacheFile.Section.ITEM_LAYERS, new ModelCacheFile.Out().writeInt(3).toByteArray()));

        ModelCacheFile.Contents read = ModelCacheFile.read(file, "key");
        ByteBuffer geometry = read.section(ModelCacheFile.Section.GEOMETRY);
        geometry.getInt();

        // Reading one section, or one copy of it, doesn't move another
        assertEquals(1, read.section(ModelCacheFile.Section.GEOMETRY).getInt());
        assertEquals(3, read.section(ModelCacheFile.Section.ITEM_LAYERS).getInt());
        assertEquals(2, geometry.getInt());
    }

    @Test
    void anEntryForOtherPacksOrAnotherVersionIsNotUsed() throws IOException {
        Path file = folder.resolve("entry.models");
        ModelCacheFile.write(file, "packs-as-they-were", new ModelCacheFile.Strings(), Map.of());

        assertNull(ModelCacheFile.read(file, "packs-as-they-are-now"));
        Files.write(file, new byte[] {'Q', 'M', 'D', 'L', 0, 0, 0, 99});
        assertNull(ModelCacheFile.read(file, "packs-as-they-were"));
        Files.write(file, new byte[] {'Q', 'A', 'T', 'L', 0, 0, 0, 1});
        assertNull(ModelCacheFile.read(file, "packs-as-they-were"));
    }

    @Test
    void aFileCutShortIsAnError() throws IOException {
        Path file = folder.resolve("entry.models");
        ModelCacheFile.Strings strings = new ModelCacheFile.Strings();
        strings.id("minecraft:block/stone");
        ModelCacheFile.write(file, "key", strings, Map.of(ModelCacheFile.Section.MODELS, new byte[1000]));
        byte[] whole = Files.readAllBytes(file);

        for (int length : new int[] {whole.length - 1, whole.length - 600, 30}) {
            Files.write(file, Arrays.copyOf(whole, length));
            assertThrows(IOException.class, () -> ModelCacheFile.read(file, "key"), "cut to " + length + " bytes");
        }
    }
}
