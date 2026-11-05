package sh.pustka.quench.impl.anneal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

import net.minecraft.core.IdMapper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.level.chunk.Strategy;
import org.junit.jupiter.api.Test;

/** Runs against Minecraft's real NBT and bit-packing classes, from the test classpath. */
class ChunkPlaceholdersTest {
    /** A world with Example Mod removed: nothing from it is registered. */
    private static final Predicate<String> MOD_REMOVED = name -> !name.startsWith("examplemod:");
    private static final Predicate<String> MOD_INSTALLED = name -> true;
    private static final int CHUNK_X = 2;
    private static final int CHUNK_Z = -1;
    private static final int SECTION_Y = -1;

    @Test
    void removedModsBlocksBecomePlaceholdersThatRememberThem() {
        CompoundTag chunk = chunkWithRubies();

        ChunkPlaceholders.Result result = ChunkPlaceholders.convert(chunk, MOD_REMOVED);

        assertEquals(3, result.placed());
        assertEquals(Set.of("examplemod"), result.missingNamespaces());
        String[] blocks = blocks(section(chunk));
        assertEquals(ChunkPlaceholders.PLACEHOLDER, blocks[index(1, 2, 3)]);
        assertEquals(ChunkPlaceholders.PLACEHOLDER, blocks[index(15, 15, 15)]);
        assertEquals(ChunkPlaceholders.PLACEHOLDER, blocks[index(4, 4, 4)]);
        assertEquals("minecraft:stone", blocks[index(0, 0, 0)]);
        assertEquals("minecraft:air", blocks[index(5, 5, 5)]);
        assertEquals("minecraft:lava{level=8}", blocks[index(6, 6, 6)]);
        assertEquals(Set.of("minecraft:air", "minecraft:stone", "minecraft:lava{level=8}", ChunkPlaceholders.PLACEHOLDER),
                Set.copyOf(palette(section(chunk))));
        // Saved the way Minecraft 26.3 saves a default state: as the block's name alone
        assertTrue(paletteList(section(chunk)).contains(StringTag.valueOf(ChunkPlaceholders.PLACEHOLDER)));

        CompoundTag withChest = blockEntityAt(chunk, worldX(1), worldY(2), worldZ(3));
        assertEquals(ChunkPlaceholders.PLACEHOLDER, withChest.getStringOr("id", ""));
        assertEquals("examplemod:ruby_block", withChest.getCompound(ChunkPlaceholders.ORIGINAL_STATE).orElseThrow().getStringOr("id", ""));
        CompoundTag chest = withChest.getCompound(ChunkPlaceholders.ORIGINAL_BLOCK_ENTITY).orElseThrow();
        assertEquals("examplemod:ruby_chest", chest.getStringOr("id", ""));
        assertEquals(42, chest.getIntOr("Gems", 0), "the mod's block entity data is kept exactly");

        CompoundTag plain = blockEntityAt(chunk, worldX(15), worldY(15), worldZ(15));
        assertEquals(ChunkPlaceholders.PLACEHOLDER, plain.getStringOr("id", ""));
        assertFalse(plain.contains(ChunkPlaceholders.ORIGINAL_BLOCK_ENTITY));

        CompoundTag lamp = blockEntityAt(chunk, worldX(4), worldY(4), worldZ(4)).getCompound(ChunkPlaceholders.ORIGINAL_STATE).orElseThrow();
        assertEquals("true", lamp.getCompoundOrEmpty("properties").getStringOr("lit", ""), "block state properties are kept");

        // Saved for the old blocks, so Minecraft has to work them out again
        assertFalse(chunk.getBooleanOr("isLightOn", true));
        assertFalse(chunk.contains("Heightmaps"));
        assertFalse(section(chunk).contains("SkyLight"));
        assertFalse(section(chunk).contains("BlockLight"));
    }

    @Test
    void placeholdersTurnBackWhenTheModReturns() {
        CompoundTag chunk = chunkWithRubies();
        String[] before = blocks(section(chunk));
        ChunkPlaceholders.convert(chunk, MOD_REMOVED);

        ChunkPlaceholders.Result result = ChunkPlaceholders.convert(chunk, MOD_INSTALLED);

        assertEquals(3, result.restored());
        assertEquals(0, result.placed());
        assertEquals(List.of(before), List.of(blocks(section(chunk))), "every block is back where it was");
        CompoundTag chest = blockEntityAt(chunk, worldX(1), worldY(2), worldZ(3));
        assertEquals("examplemod:ruby_chest", chest.getStringOr("id", ""));
        assertEquals(42, chest.getIntOr("Gems", 0));
        assertNull(blockEntityAt(chunk, worldX(15), worldY(15), worldZ(15)), "the plain block had no block entity before");
        assertNull(blockEntityAt(chunk, worldX(4), worldY(4), worldZ(4)));
    }

    @Test
    void placeholdersStayWhileTheModIsStillMissing() {
        CompoundTag chunk = chunkWithRubies();
        ChunkPlaceholders.convert(chunk, MOD_REMOVED);
        CompoundTag converted = chunk.copy();

        ChunkPlaceholders.Result again = ChunkPlaceholders.convert(chunk, MOD_REMOVED);

        assertFalse(again.changed());
        assertEquals(converted, chunk, "left exactly as saved");
    }

    /** With no mods removed, chunks must load exactly as vanilla would load them. */
    @Test
    void chunksWithoutUnknownBlocksAreLeftAlone() {
        CompoundTag chunk = chunkWithRubies();
        ChunkPlaceholders.convert(chunk, MOD_INSTALLED);

        assertEquals(chunkWithRubies(), chunk);
    }

    /** Anneal stands in for mods only; a vanilla name it can't find is Minecraft's to deal with. */
    @Test
    void vanillaBlocksAreNeverReplaced() {
        CompoundTag chunk = chunkWithRubies();

        ChunkPlaceholders.Result result = ChunkPlaceholders.convert(chunk, name -> false);

        assertEquals(Set.of("examplemod"), result.missingNamespaces());
        assertEquals(Set.of("minecraft:air", "minecraft:stone", "minecraft:lava{level=8}", ChunkPlaceholders.PLACEHOLDER),
                Set.copyOf(palette(section(chunk))));
    }

    /** A palette written some other way, by another version or a broken tool, is left to Minecraft. */
    @Test
    void sectionsWithPaletteEntriesOfAnotherFormAreLeftAlone() {
        CompoundTag chunk = chunkWithRubies();
        paletteList(section(chunk)).add(IntTag.valueOf(7));
        CompoundTag before = chunk.copy();

        assertFalse(ChunkPlaceholders.convert(chunk, MOD_REMOVED).changed());
        assertEquals(before, chunk);
    }

    @Test
    void largePalettesRoundTrip() {
        // 40 kinds of block need 6 bits per block, past the 4-bit minimum
        List<Tag> palette = new ArrayList<>();
        for (int i = 0; i < 39; i++) {
            palette.add(StringTag.valueOf("minecraft:block_" + i));
        }
        palette.add(StringTag.valueOf("examplemod:ruby_block"));
        int[] indices = new int[4096];
        int rubies = 0;
        for (int i = 0; i < indices.length; i++) {
            indices[i] = i % palette.size();
            if (indices[i] == palette.size() - 1) {
                rubies++;
            }
        }
        CompoundTag chunk = chunk(section(palette, indices), new ListTag());
        String[] before = blocks(section(chunk));

        assertEquals(rubies, ChunkPlaceholders.convert(chunk, MOD_REMOVED).placed());
        assertEquals(rubies, ChunkPlaceholders.convert(chunk, MOD_INSTALLED).restored());

        assertEquals(List.of(before), List.of(blocks(section(chunk))));
    }

    /**
     * A chunk Minecraft 26.3 saved itself, with Example Mod's ruby block at 0, 100, 0, so the test
     * reads the palettes, block states and packing exactly as the game writes them.
     */
    @Test
    void aChunkSavedByMinecraftRoundTrips() throws Exception {
        CompoundTag chunk;
        try (InputStream in = ChunkPlaceholdersTest.class.getResourceAsStream("chunk-with-ruby-block.nbt")) {
            chunk = NbtIo.readCompressed(in, NbtAccounter.unlimitedHeap());
        }
        Map<Integer, String[]> before = allBlocks(chunk);
        assertEquals("examplemod:ruby_block", before.get(6)[(100 - 96) << 8]);

        ChunkPlaceholders.Result removed = ChunkPlaceholders.convert(chunk, MOD_REMOVED);

        assertEquals(1, removed.placed(), "only the ruby block is replaced");
        Map<Integer, String[]> placeholders = allBlocks(chunk);
        for (Map.Entry<Integer, String[]> section : before.entrySet()) {
            String[] blocks = section.getValue().clone();
            if (section.getKey() == 6) {
                blocks[(100 - 96) << 8] = ChunkPlaceholders.PLACEHOLDER;
            }
            assertEquals(List.of(blocks), List.of(placeholders.get(section.getKey())), "section " + section.getKey());
        }

        assertEquals(1, ChunkPlaceholders.convert(chunk, MOD_INSTALLED).restored());

        Map<Integer, String[]> restored = allBlocks(chunk);
        for (Map.Entry<Integer, String[]> section : before.entrySet()) {
            assertEquals(List.of(section.getValue()), List.of(restored.get(section.getKey())), "section " + section.getKey());
        }
        assertEquals(0, chunk.getList("block_entities").orElseThrow().size());
    }

    /** Ties the bit count Anneal packs with to the one Minecraft's own block-state strategy reads with. */
    @Test
    void storageBitsMatchMinecraftsStrategy() throws Exception {
        IdMapper<String> states = new IdMapper<>();
        for (int i = 0; i < 30000; i++) {
            states.add("state" + i);
        }
        Strategy<String> strategy = Strategy.createForBlockStates(states);
        Method forSize = Strategy.class.getDeclaredMethod("getConfigurationForPaletteSize", int.class);
        forSize.setAccessible(true);
        for (int size = 1; size <= 4096; size++) {
            Object configuration = forSize.invoke(strategy, size);
            int expected = (int) configuration.getClass().getMethod("bitsInStorage").invoke(configuration);
            assertEquals(expected, ChunkPlaceholders.storageBits(size), "palette of " + size);
        }
    }

    // A chunk at (2, -1) with one section at y -1: stone at the bottom layer, air elsewhere, some
    // lava, and three blocks from a mod: two ruby blocks, one with a block entity, and a lit lamp

    private static CompoundTag chunkWithRubies() {
        CompoundTag lava = new CompoundTag();
        lava.putString("id", "minecraft:lava");
        CompoundTag lavaProperties = new CompoundTag();
        lavaProperties.putString("level", "8");
        lava.put("properties", lavaProperties);
        CompoundTag lamp = new CompoundTag();
        lamp.putString("id", "examplemod:ruby_lamp");
        CompoundTag lampProperties = new CompoundTag();
        lampProperties.putString("lit", "true");
        lamp.put("properties", lampProperties);
        List<Tag> palette = List.of(StringTag.valueOf("minecraft:air"), StringTag.valueOf("minecraft:stone"),
                StringTag.valueOf("examplemod:ruby_block"), lava, lamp);

        int[] indices = new int[4096];
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                indices[index(x, 0, z)] = 1;
            }
        }
        indices[index(1, 2, 3)] = 2;
        indices[index(15, 15, 15)] = 2;
        indices[index(6, 6, 6)] = 3;
        indices[index(4, 4, 4)] = 4;

        CompoundTag chest = new CompoundTag();
        chest.putString("id", "examplemod:ruby_chest");
        chest.putInt("x", worldX(1));
        chest.putInt("y", worldY(2));
        chest.putInt("z", worldZ(3));
        chest.putInt("Gems", 42);
        CompoundTag furnace = new CompoundTag();
        furnace.putString("id", "minecraft:furnace");
        furnace.putInt("x", worldX(0));
        furnace.putInt("y", worldY(0));
        furnace.putInt("z", worldZ(0));
        ListTag entities = new ListTag();
        entities.add(furnace);
        entities.add(chest);
        return chunk(section(palette, indices), entities);
    }

    private static CompoundTag chunk(CompoundTag section, ListTag blockEntities) {
        CompoundTag chunk = new CompoundTag();
        chunk.putInt("xPos", CHUNK_X);
        chunk.putInt("zPos", CHUNK_Z);
        chunk.putBoolean("isLightOn", true);
        CompoundTag heightmaps = new CompoundTag();
        heightmaps.putLongArray("MOTION_BLOCKING", new long[37]);
        chunk.put("Heightmaps", heightmaps);
        ListTag sections = new ListTag();
        sections.add(section);
        chunk.put("sections", sections);
        chunk.put("block_entities", blockEntities);
        return chunk;
    }

    private static CompoundTag section(List<Tag> entries, int[] indices) {
        ListTag palette = new ListTag();
        entries.forEach(entry -> palette.add(entry.copy()));
        SimpleBitStorage storage = new SimpleBitStorage(ChunkPlaceholders.storageBits(entries.size()), 4096);
        for (int i = 0; i < 4096; i++) {
            storage.set(i, indices[i]);
        }
        CompoundTag states = new CompoundTag();
        states.put("palette", palette);
        states.putLongArray("data", storage.getRaw());
        CompoundTag section = new CompoundTag();
        section.putByte("Y", (byte) SECTION_Y);
        section.put("block_states", states);
        section.putByteArray("SkyLight", new byte[2048]);
        section.putByteArray("BlockLight", new byte[2048]);
        return section;
    }

    private static CompoundTag section(CompoundTag chunk) {
        return chunk.getList("sections").orElseThrow().getCompound(0).orElseThrow();
    }

    private static ListTag paletteList(CompoundTag section) {
        return section.getCompound("block_states").orElseThrow().getList("palette").orElseThrow();
    }

    private static List<String> palette(CompoundTag section) {
        return paletteList(section).stream().map(ChunkPlaceholdersTest::state).toList();
    }

    /** "minecraft:stone" for a default state, "minecraft:lava{level=8}" for others, however it's saved. */
    private static String state(Tag entry) {
        if (entry instanceof StringTag(String name)) {
            return name;
        }
        CompoundTag state = (CompoundTag) entry;
        CompoundTag properties = state.getCompoundOrEmpty("properties");
        if (properties.isEmpty()) {
            return state.getStringOr("id", "");
        }
        Map<String, String> sorted = new TreeMap<>();
        properties.keySet().forEach(key -> sorted.put(key, properties.getStringOr(key, "")));
        return state.getStringOr("id", "") + sorted;
    }

    /** Each block's state, read back the way Minecraft would unpack the section. */
    private static String[] blocks(CompoundTag section) {
        List<String> palette = palette(section);
        String[] blocks = new String[4096];
        if (palette.size() == 1) {
            Arrays.fill(blocks, palette.getFirst());
            return blocks;
        }
        SimpleBitStorage storage = new SimpleBitStorage(ChunkPlaceholders.storageBits(palette.size()), 4096,
                section.getCompound("block_states").orElseThrow().getLongArray("data").orElseThrow());
        for (int i = 0; i < 4096; i++) {
            blocks[i] = palette.get(storage.get(i));
        }
        return blocks;
    }

    private static Map<Integer, String[]> allBlocks(CompoundTag chunk) {
        Map<Integer, String[]> sections = new TreeMap<>();
        ListTag list = chunk.getList("sections").orElseThrow();
        for (int i = 0; i < list.size(); i++) {
            CompoundTag section = list.getCompoundOrEmpty(i);
            if (section.contains("block_states")) {
                sections.put((int) section.getByteOr("Y", (byte) 0), blocks(section));
            }
        }
        assertNotEquals(0, sections.size());
        return sections;
    }

    private static CompoundTag blockEntityAt(CompoundTag chunk, int x, int y, int z) {
        Map<String, CompoundTag> found = new HashMap<>();
        ListTag list = chunk.getList("block_entities").orElseThrow();
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entity = list.getCompoundOrEmpty(i);
            found.put(entity.getIntOr("x", 0) + "," + entity.getIntOr("y", 0) + "," + entity.getIntOr("z", 0), entity);
        }
        return found.get(x + "," + y + "," + z);
    }

    private static int index(int x, int y, int z) {
        return (y * 16 + z) * 16 + x;
    }

    private static int worldX(int x) {
        return CHUNK_X * 16 + x;
    }

    private static int worldY(int y) {
        return SECTION_Y * 16 + y;
    }

    private static int worldZ(int z) {
        return CHUNK_Z * 16 + z;
    }
}
