package sh.pustka.quench.impl.anneal;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.SimpleBitStorage;

/**
 * Rewrites a saved chunk's NBT before Minecraft reads it, so a removed mod's blocks survive:
 * <ul>
 *   <li>a block whose name no longer exists becomes {@code quench:placeholder}, and a placeholder
 *       block entity at that spot keeps the original block state and the original block entity;</li>
 *   <li>a placeholder whose original block exists again turns back into it, block entity and all.</li>
 * </ul>
 * Vanilla would instead replace unknown blocks with air and drop their block entities, for good.
 *
 * <p>It works on the NBT alone, so Minecraft's chunk code never sees a block it doesn't know.
 * Minecraft 26.3 saves each palette entry as the block's name for its default state, such as
 * {@code "minecraft:stone"}, or as {@code {id, properties}} for any other state. A section with
 * anything else in its palette is left to Minecraft, and so are vanilla's own block names: Anneal
 * only stands in for mods. Sections are repacked with Minecraft's own {@link SimpleBitStorage},
 * using the bit count its block-state palette reads with. A changed chunk has its light and
 * heightmaps recomputed by Minecraft. Chunks without unknown blocks or placeholders are left as
 * they are, byte for byte.
 */
public final class ChunkPlaceholders {
    public static final String PLACEHOLDER = "quench:placeholder";
    public static final String ORIGINAL_STATE = "original_state";
    public static final String ORIGINAL_BLOCK_ENTITY = "original_block_entity";
    private static final int SECTION_BLOCKS = 16 * 16 * 16;
    private static final StringTag AIR = StringTag.valueOf("minecraft:air");

    /**
     * What a conversion did.
     *
     * @param missingNamespaces namespaces of blocks that became placeholders, usually removed mods' ids
     */
    public record Result(int placed, int restored, Set<String> missingNamespaces) {
        public boolean changed() {
            return placed > 0 || restored > 0;
        }
    }

    private ChunkPlaceholders() {
    }

    /** @param blockExists whether a block name, such as "examplemod:ruby_block", is registered */
    public static Result convert(CompoundTag chunk, Predicate<String> blockExists) {
        ListTag sections = chunk.getList("sections").orElse(null);
        if (sections == null) {
            return new Result(0, 0, Set.of());
        }
        int chunkX = chunk.getIntOr("xPos", 0);
        int chunkZ = chunk.getIntOr("zPos", 0);
        BlockEntities blockEntities = null;
        int placed = 0;
        int restored = 0;
        Set<String> missing = new TreeSet<>();

        for (int s = 0; s < sections.size(); s++) {
            CompoundTag section = sections.getCompound(s).orElse(null);
            CompoundTag states = section == null ? null : section.getCompound("block_states").orElse(null);
            ListTag palette = states == null ? null : states.getList("palette").orElse(null);
            String[] names = palette == null || palette.isEmpty() ? null : names(palette);
            if (names == null) {
                continue;
            }
            boolean[] unknown = new boolean[names.length];
            boolean needsWork = false;
            for (int i = 0; i < names.length; i++) {
                if (names[i].equals(PLACEHOLDER)) {
                    needsWork = true;
                } else if (!isVanilla(names[i]) && !blockExists.test(names[i])) {
                    unknown[i] = true;
                    needsWork = true;
                }
            }
            if (!needsWork) {
                continue;
            }
            int[] indices = decode(states, names.length);
            if (indices == null) {
                continue; // Malformed; Minecraft reports it when it reads the section
            }
            if (blockEntities == null) {
                blockEntities = new BlockEntities(chunk);
            }

            int sectionY = section.getByteOr("Y", (byte) 0);
            Palette rebuilt = new Palette();
            int[] remapped = new int[SECTION_BLOCKS];
            int changes = placed + restored;
            for (int i = 0; i < SECTION_BLOCKS; i++) {
                int entry = indices[i];
                int x = chunkX * 16 + (i & 15);
                int y = sectionY * 16 + (i >> 8);
                int z = chunkZ * 16 + ((i >> 4) & 15);
                if (unknown[entry]) {
                    remapped[i] = rebuilt.indexOf(StringTag.valueOf(PLACEHOLDER));
                    blockEntities.put(x, y, z, placeholderEntity(x, y, z, asCompound(palette.get(entry)), blockEntities.remove(x, y, z)));
                    missing.add(namespace(names[entry]));
                    placed++;
                } else if (names[entry].equals(PLACEHOLDER)) {
                    CompoundTag original = restorable(blockEntities.get(x, y, z), blockExists);
                    if (original != null) {
                        CompoundTag placeholder = blockEntities.remove(x, y, z);
                        remapped[i] = rebuilt.indexOf(original);
                        CompoundTag originalEntity = placeholder.getCompound(ORIGINAL_BLOCK_ENTITY).orElse(null);
                        if (originalEntity != null) {
                            blockEntities.put(x, y, z, originalEntity.copy());
                        }
                        restored++;
                    } else {
                        remapped[i] = rebuilt.indexOf(palette.get(entry));
                    }
                } else {
                    remapped[i] = rebuilt.indexOf(palette.get(entry));
                }
            }
            // A section whose placeholders all stay, their mods still missing, is left as saved
            if (placed + restored > changes) {
                encode(states, rebuilt.entries, remapped);
            }
        }

        if (blockEntities != null && (placed > 0 || restored > 0)) {
            blockEntities.writeBack();
            forgetLightAndHeightmaps(chunk, sections);
        }
        return new Result(placed, restored, missing);
    }

    /** Receives each leftover block found: the missing block's name and where it is. */
    @FunctionalInterface
    interface BlockSink {
        void found(String name, int x, int y, int z);
    }

    /**
     * Finds a removed mod's blocks in a saved chunk: its placeholders, and its blocks in chunks
     * that haven't loaded since the mod went, which would become placeholders when they do. With
     * {@code delete}, it replaces them with air, along with what they kept, such as a modded
     * chest's contents, and has Minecraft recompute the chunk's light.
     *
     * @param leftover whether a missing block's name counts, such as one from the mod being deleted
     * @return how many blocks it found
     */
    static int leftovers(CompoundTag chunk, Predicate<String> leftover, BlockSink sink, boolean delete) {
        ListTag sections = chunk.getList("sections").orElse(null);
        if (sections == null) {
            return 0;
        }
        int chunkX = chunk.getIntOr("xPos", 0);
        int chunkZ = chunk.getIntOr("zPos", 0);
        BlockEntities blockEntities = null;
        int found = 0;

        for (int s = 0; s < sections.size(); s++) {
            CompoundTag section = sections.getCompound(s).orElse(null);
            CompoundTag states = section == null ? null : section.getCompound("block_states").orElse(null);
            ListTag palette = states == null ? null : states.getList("palette").orElse(null);
            String[] names = palette == null || palette.isEmpty() ? null : names(palette);
            if (names == null) {
                continue;
            }
            boolean[] missing = new boolean[names.length];
            boolean candidates = false;
            for (int i = 0; i < names.length; i++) {
                if (names[i].equals(PLACEHOLDER)) {
                    candidates = true;
                } else if (!isVanilla(names[i]) && leftover.test(names[i])) {
                    missing[i] = true;
                    candidates = true;
                }
            }
            if (!candidates) {
                continue;
            }
            int[] indices = decode(states, names.length);
            if (indices == null) {
                continue;
            }
            if (blockEntities == null) {
                blockEntities = new BlockEntities(chunk);
            }

            int sectionY = section.getByteOr("Y", (byte) 0);
            Palette rebuilt = new Palette();
            int[] remapped = new int[SECTION_BLOCKS];
            int foundHere = 0;
            for (int i = 0; i < SECTION_BLOCKS; i++) {
                int entry = indices[i];
                int x = chunkX * 16 + (i & 15);
                int y = sectionY * 16 + (i >> 8);
                int z = chunkZ * 16 + ((i >> 4) & 15);
                String name = null;
                if (missing[entry]) {
                    name = names[entry];
                } else if (names[entry].equals(PLACEHOLDER)) {
                    String original = originalName(blockEntities.get(x, y, z));
                    name = original != null && leftover.test(original) ? original : null;
                }
                if (name == null) {
                    remapped[i] = rebuilt.indexOf(palette.get(entry));
                    continue;
                }
                sink.found(name, x, y, z);
                foundHere++;
                remapped[i] = rebuilt.indexOf(AIR);
                if (delete) {
                    blockEntities.remove(x, y, z);
                }
            }
            if (delete && foundHere > 0) {
                encode(states, rebuilt.entries, remapped);
            }
            found += foundHere;
        }

        if (delete && found > 0) {
            blockEntities.writeBack();
            forgetLightAndHeightmaps(chunk, sections);
            // Ticks Minecraft scheduled for the deleted blocks, which it would skip anyway
            chunk.getList("block_ticks").ifPresent(ticks -> ticks.removeIf(tick ->
                    tick instanceof CompoundTag scheduled && scheduled.getString("i").map(leftover::test).orElse(false)));
        }
        return found;
    }

    /** The name of the block a placeholder block entity stands in for, or null if it isn't one. */
    private static String originalName(CompoundTag blockEntity) {
        if (blockEntity == null || !blockEntity.getStringOr("id", "").equals(PLACEHOLDER)) {
            return null;
        }
        return blockEntity.getCompound(ORIGINAL_STATE).flatMap(state -> state.getString("id")).orElse(null);
    }

    /**
     * The bits per block Minecraft reads a block-state section with: none for a single-entry
     * palette, otherwise enough for the palette's size but at least 4. This matches 26.3's
     * block-state {@code Strategy}: sizes up to 16 use 4 bits, up to 256 use their own count, and
     * larger ones too.
     */
    static int storageBits(int paletteSize) {
        if (paletteSize <= 1) {
            return 0;
        }
        int bits = 32 - Integer.numberOfLeadingZeros(paletteSize - 1);
        return Math.max(4, bits);
    }

    /** Each palette entry's block name, or null if any entry isn't in a form 26.3 writes. */
    private static String[] names(ListTag palette) {
        String[] names = new String[palette.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = name(palette.get(i));
            if (names[i] == null || names[i].isEmpty()) {
                return null;
            }
        }
        return names;
    }

    private static String name(Tag entry) {
        if (entry instanceof StringTag(String name)) {
            return name;
        }
        if (entry instanceof CompoundTag state) {
            return state.getString("id").orElse(null);
        }
        return null;
    }

    /** A palette entry as {id, properties}, the form Minecraft reads for any state. */
    private static CompoundTag asCompound(Tag entry) {
        if (entry instanceof CompoundTag state) {
            return state.copy();
        }
        CompoundTag state = new CompoundTag();
        state.putString("id", name(entry));
        return state;
    }

    private static boolean isVanilla(String name) {
        return name.startsWith("minecraft:") || name.indexOf(':') < 0;
    }

    /** Each block's palette index, or null if the section's data doesn't fit its palette. */
    private static int[] decode(CompoundTag states, int paletteSize) {
        int[] indices = new int[SECTION_BLOCKS];
        if (paletteSize == 1) {
            return indices;
        }
        long[] data = states.getLongArray("data").orElse(null);
        if (data == null) {
            return null;
        }
        SimpleBitStorage storage;
        try {
            storage = new SimpleBitStorage(storageBits(paletteSize), SECTION_BLOCKS, data);
        } catch (RuntimeException e) {
            return null;
        }
        for (int i = 0; i < SECTION_BLOCKS; i++) {
            indices[i] = storage.get(i);
            if (indices[i] >= paletteSize) {
                return null;
            }
        }
        return indices;
    }

    private static void encode(CompoundTag states, List<Tag> palette, int[] indices) {
        ListTag list = new ListTag();
        list.addAll(palette);
        states.put("palette", list);
        if (palette.size() == 1) {
            states.remove("data");
            return;
        }
        SimpleBitStorage storage = new SimpleBitStorage(storageBits(palette.size()), SECTION_BLOCKS);
        for (int i = 0; i < SECTION_BLOCKS; i++) {
            storage.set(i, indices[i]);
        }
        states.putLongArray("data", storage.getRaw());
    }

    /**
     * Drops the light and heightmaps saved for the old blocks, as Minecraft's own upgrade fixes do
     * after changing blocks, so it works them out again: a placeholder neither glows nor lets light
     * through like the mod's lamp or glass it stands in for.
     */
    private static void forgetLightAndHeightmaps(CompoundTag chunk, ListTag sections) {
        chunk.putBoolean("isLightOn", false);
        chunk.remove("Heightmaps");
        for (int s = 0; s < sections.size(); s++) {
            sections.getCompound(s).ifPresent(section -> {
                section.remove("BlockLight");
                section.remove("SkyLight");
            });
        }
    }

    /** The original state a placeholder block entity remembers, if that block exists again. */
    private static CompoundTag restorable(CompoundTag blockEntity, Predicate<String> blockExists) {
        if (blockEntity == null || !blockEntity.getStringOr("id", "").equals(PLACEHOLDER)) {
            return null;
        }
        CompoundTag original = blockEntity.getCompound(ORIGINAL_STATE).orElse(null);
        String name = original == null ? null : original.getString("id").orElse(null);
        return name != null && blockExists.test(name) ? original.copy() : null;
    }

    private static CompoundTag placeholderEntity(int x, int y, int z, CompoundTag originalState, CompoundTag originalEntity) {
        CompoundTag entity = new CompoundTag();
        entity.putString("id", PLACEHOLDER);
        entity.putInt("x", x);
        entity.putInt("y", y);
        entity.putInt("z", z);
        entity.put(ORIGINAL_STATE, originalState);
        if (originalEntity != null) {
            entity.put(ORIGINAL_BLOCK_ENTITY, originalEntity);
        }
        return entity;
    }

    private static String namespace(String name) {
        int colon = name.indexOf(':');
        return colon < 0 ? "minecraft" : name.substring(0, colon);
    }

    /**
     * A section's new palette: each distinct state once, in first-use order. {@code "x"} and
     * {@code {id: "x"}} are the same state, so they share an entry.
     */
    private static final class Palette {
        final List<Tag> entries = new ArrayList<>();
        private final Map<CompoundTag, Integer> index = new HashMap<>();

        int indexOf(Tag state) {
            CompoundTag key = asCompound(state);
            if (key.getCompound("properties").map(CompoundTag::isEmpty).orElse(false)) {
                key.remove("properties");
            }
            return index.computeIfAbsent(key, k -> {
                entries.add(state);
                return entries.size() - 1;
            });
        }
    }

    /** The chunk's block entities by position, written back only if something changed. */
    private static final class BlockEntities {
        private final CompoundTag chunk;
        private final Map<Long, CompoundTag> byPosition = new LinkedHashMap<>();
        private final List<Tag> withoutPosition = new ArrayList<>();

        BlockEntities(CompoundTag chunk) {
            this.chunk = chunk;
            ListTag list = chunk.getList("block_entities").orElse(new ListTag());
            for (int i = 0; i < list.size(); i++) {
                CompoundTag entity = list.getCompound(i).orElse(null);
                if (entity != null && entity.contains("x") && entity.contains("y") && entity.contains("z")) {
                    byPosition.put(key(entity.getIntOr("x", 0), entity.getIntOr("y", 0), entity.getIntOr("z", 0)), entity);
                } else {
                    withoutPosition.add(list.get(i));
                }
            }
        }

        CompoundTag get(int x, int y, int z) {
            return byPosition.get(key(x, y, z));
        }

        CompoundTag remove(int x, int y, int z) {
            return byPosition.remove(key(x, y, z));
        }

        void put(int x, int y, int z, CompoundTag entity) {
            entity.putInt("x", x);
            entity.putInt("y", y);
            entity.putInt("z", z);
            byPosition.put(key(x, y, z), entity);
        }

        void writeBack() {
            ListTag list = new ListTag();
            list.addAll(withoutPosition);
            list.addAll(byPosition.values());
            chunk.put("block_entities", list);
        }

        private static long key(int x, int y, int z) {
            return ((long) x & 0x3FFFFFFL) << 38 | ((long) z & 0x3FFFFFFL) << 12 | ((long) y & 0xFFFL);
        }
    }
}
