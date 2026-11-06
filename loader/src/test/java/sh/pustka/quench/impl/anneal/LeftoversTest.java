package sh.pustka.quench.impl.anneal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.util.SimpleBitStorage;
import org.junit.jupiter.api.Test;

import sh.pustka.quench.impl.anneal.Leftovers.Kind;

/**
 * Runs against data Minecraft 26.3 saved itself, from a dedicated server with Example Mod:
 * chunk (10, 10) saved with the mod installed, so its rubies are as the mod saved them, and
 * chunk (0, 0) saved after the mod was removed, so Anneal had made them placeholders. Each has
 * five ruby blocks, a chest holding five rubies and a shulker box with two more and a diamond,
 * a ruby marker ridden by an armor stand, three dropped rubies, and an armor stand holding a
 * ruby and wearing a diamond helmet.
 */
class LeftoversTest {
    /** A world with Example Mod removed: nothing from it is registered. */
    private static final Leftovers.Rules REMOVED = rules(name -> !name.startsWith("examplemod:"), namespace -> true);
    private static final Leftovers.Rules INSTALLED = rules(name -> true, namespace -> true);
    /** Example Mod is removed, but what's asked about is another mod's. */
    private static final Leftovers.Rules OTHER_MOD = rules(name -> !name.startsWith("examplemod:"), "othermod"::equals);
    private static final List<String> FIXTURES = List.of("leftovers-chunk.nbt", "leftovers-chunk-placeholders.nbt",
            "leftovers-entities.nbt", "leftovers-entities-placeholders.nbt");

    @Test
    void findsWhatAModRemovedSinceTheChunkWasSavedLeftBehind() {
        CompoundTag chunk = fixture("leftovers-chunk.nbt");
        CompoundTag entities = fixture("leftovers-entities.nbt");
        CompoundTag chunkBefore = chunk.copy();
        CompoundTag entitiesBefore = entities.copy();
        List<Found> found = new ArrayList<>();

        assertFalse(Leftovers.chunk(chunk, REMOVED, sink(found), false));
        assertFalse(Leftovers.entityChunk(entities, REMOVED, sink(found), false));

        assertEquals(5, total(found, Kind.BLOCK));
        // The chest's, the shulker box's in it, the dropped ones and the armor stand's
        assertEquals(5 + 2 + 3 + 1, total(found, Kind.ITEM));
        assertEquals(1, total(found, Kind.ENTITY));
        assertEquals(Set.of("examplemod:ruby_block", "examplemod:ruby_marker"), ids(found));
        assertTrue(found.contains(new Found(Kind.BLOCK, "examplemod:ruby_block", 1, new BlockPos(163, 100, 160))));
        assertTrue(found.contains(new Found(Kind.ITEM, "examplemod:ruby_block", 2, new BlockPos(165, 100, 165))));
        assertTrue(found.contains(new Found(Kind.ENTITY, "examplemod:ruby_marker", 1, new BlockPos(168, 100, 168))));
        // Looking changes nothing
        assertEquals(chunkBefore, chunk);
        assertEquals(entitiesBefore, entities);
    }

    @Test
    void findsWhatAnnealKeptAsPlaceholdersByWhatTheyStandFor() {
        List<Found> found = new ArrayList<>();

        Leftovers.chunk(fixture("leftovers-chunk-placeholders.nbt"), REMOVED, sink(found), false);
        Leftovers.entityChunk(fixture("leftovers-entities-placeholders.nbt"), REMOVED, sink(found), false);

        assertEquals(5, total(found, Kind.BLOCK));
        assertEquals(5 + 2 + 3 + 1, total(found, Kind.ITEM));
        assertEquals(1, total(found, Kind.ENTITY));
        assertEquals(Set.of("examplemod:ruby_block", "examplemod:ruby_marker"), ids(found));
        assertTrue(found.contains(new Found(Kind.BLOCK, "examplemod:ruby_block", 1, new BlockPos(3, 100, 0))));
        assertTrue(found.contains(new Found(Kind.ENTITY, "examplemod:ruby_marker", 1, new BlockPos(8, 100, 8))));
    }

    @Test
    void deletedBlocksTurnToAirAndEveryOtherBlockStays() {
        CompoundTag chunk = fixture("leftovers-chunk.nbt");
        Map<BlockPos, String> before = blocks(chunk);

        assertTrue(Leftovers.chunk(chunk, REMOVED, sink(new ArrayList<>()), true));

        Map<BlockPos, String> after = blocks(chunk);
        assertEquals(5, before.values().stream().filter(name -> name.startsWith("examplemod:")).count());
        assertEquals(before.keySet(), after.keySet());
        before.forEach((pos, name) -> assertEquals(name.startsWith("examplemod:") ? "minecraft:air" : name, after.get(pos), pos.toString()));
        assertFalse(chunk.toString().contains("examplemod"));
        // Minecraft works out the light and heightmaps again, as for any changed blocks
        assertFalse(chunk.getBooleanOr("isLightOn", true));
        assertFalse(chunk.contains("Heightmaps"));
        List<Found> again = new ArrayList<>();
        Leftovers.chunk(chunk, REMOVED, sink(again), false);
        assertEquals(List.of(), again);
    }

    @Test
    void deletedPlaceholdersTurnToAirAndTakeWhatTheyKept() {
        CompoundTag chunk = fixture("leftovers-chunk-placeholders.nbt");
        Map<BlockPos, String> before = blocks(chunk);

        assertTrue(Leftovers.chunk(chunk, REMOVED, sink(new ArrayList<>()), true));

        Map<BlockPos, String> after = blocks(chunk);
        assertEquals(5, before.values().stream().filter(Leftovers.PLACEHOLDER::equals).count());
        before.forEach((pos, name) -> assertEquals(name.equals(Leftovers.PLACEHOLDER) ? "minecraft:air" : name, after.get(pos), pos.toString()));
        assertFalse(chunk.toString().contains(Leftovers.PLACEHOLDER));
        assertFalse(chunk.toString().contains("examplemod"));
        // The chest stays, and so does the spawner of the dungeon this chunk happens to have
        assertEquals(List.of("minecraft:chest", "minecraft:mob_spawner"),
                chunk.getListOrEmpty("block_entities").stream().map(tag -> ((CompoundTag) tag).getStringOr("id", "")).sorted().toList());
    }

    @Test
    void deletedItemsLeaveTheRestOfTheirContainers() {
        for (String name : List.of("leftovers-chunk.nbt", "leftovers-chunk-placeholders.nbt")) {
            CompoundTag chunk = fixture(name);

            Leftovers.chunk(chunk, REMOVED, sink(new ArrayList<>()), true);

            ListTag items = blockEntity(chunk, "minecraft:chest").getListOrEmpty("Items");
            assertEquals(2, items.size(), name);
            CompoundTag shulkerBox = items.getCompoundOrEmpty(0);
            assertEquals("minecraft:shulker_box", shulkerBox.getStringOr("id", ""), name);
            // The rubies' {slot, item} entry goes; the diamond's stays
            ListTag contents = shulkerBox.getCompoundOrEmpty("components").getListOrEmpty("minecraft:container");
            assertEquals(1, contents.size(), name);
            assertEquals(1, contents.getCompoundOrEmpty(0).getIntOr("slot", -1), name);
            assertEquals("minecraft:diamond", contents.getCompoundOrEmpty(0).getCompoundOrEmpty("item").getStringOr("id", ""), name);
            CompoundTag diamonds = items.getCompoundOrEmpty(1);
            assertEquals("minecraft:diamond", diamonds.getStringOr("id", ""), name);
            assertEquals(3, diamonds.getIntOr("count", 0), name);
        }
    }

    @Test
    void aDeletedEntitysRiderStaysWhereItWas() {
        for (String name : List.of("leftovers-entities.nbt", "leftovers-entities-placeholders.nbt")) {
            CompoundTag chunk = fixture(name);
            CompoundTag rider = chunk.getListOrEmpty("Entities").getCompoundOrEmpty(0).getListOrEmpty("Passengers").getCompoundOrEmpty(0).copy();

            assertTrue(Leftovers.entityChunk(chunk, REMOVED, sink(new ArrayList<>()), true), name);

            ListTag entities = chunk.getListOrEmpty("Entities");
            // The marker and the dropped rubies go; the rider, as it was, takes the marker's place
            assertEquals(2, entities.size(), name);
            assertEquals(rider, entities.getCompoundOrEmpty(0), name);
            CompoundTag holder = entities.getCompoundOrEmpty(1);
            assertEquals(Set.of("head"), holder.getCompoundOrEmpty("equipment").keySet(), name);
            assertFalse(chunk.toString().contains("examplemod"), name);
            assertFalse(chunk.toString().contains(Leftovers.PLACEHOLDER), name);
        }
    }

    @Test
    void otherModsAndModsThatAreBackAreLeftAlone() {
        for (Leftovers.Rules rules : List.of(OTHER_MOD, INSTALLED)) {
            for (String name : FIXTURES) {
                CompoundTag tag = fixture(name);
                CompoundTag before = tag.copy();
                List<Found> found = new ArrayList<>();

                // Placeholders whose mod is back aren't leftovers: they turn back when they load
                boolean changed = name.contains("entities")
                        ? Leftovers.entityChunk(tag, rules, sink(found), true)
                        : Leftovers.chunk(tag, rules, sink(found), true);

                assertFalse(changed, name);
                assertEquals(List.of(), found, name);
                assertEquals(before, tag, name);
            }
        }
    }

    @Test
    void playersLoseLeftoverItemsAndALeftoverRide() {
        CompoundTag player = fixture("leftovers-player.nbt");
        // Stacks and an entity as Minecraft saved them, in a player as Minecraft saved one
        player.put("Inventory", blockEntity(fixture("leftovers-chunk.nbt"), "minecraft:chest").getListOrEmpty("Items").copy());
        player.put("EnderItems", blockEntity(fixture("leftovers-chunk-placeholders.nbt"), "minecraft:chest").getListOrEmpty("Items").copy());
        CompoundTag ride = new CompoundTag();
        ride.put("Entity", fixture("leftovers-entities.nbt").getListOrEmpty("Entities").getCompoundOrEmpty(0).copy());
        player.put("RootVehicle", ride);
        List<Found> found = new ArrayList<>();

        assertTrue(Leftovers.player(player, REMOVED, sink(found), true));

        assertEquals(5 + 2 + 5 + 2, total(found, Kind.ITEM));
        assertEquals(1, total(found, Kind.ENTITY));
        assertEquals(2, player.getListOrEmpty("Inventory").size());
        assertEquals(2, player.getListOrEmpty("EnderItems").size());
        assertFalse(player.contains("RootVehicle"));
        assertFalse(player.toString().contains("examplemod"));
        assertFalse(player.toString().contains(Leftovers.PLACEHOLDER));
        assertEquals("minecraft:overworld", player.getStringOr("Dimension", ""));
    }

    @Test
    void aListEntryGoesWithTheLeftoverStackItHolds() throws CommandSyntaxException {
        // A villager's trades, one of them for a ruby
        CompoundTag villager = TagParser.parseCompoundFully("{id:\"minecraft:villager\",Pos:[0.5d,64.0d,0.5d],Offers:{Recipes:["
                + "{buy:{id:\"examplemod:ruby_block\",count:4},sell:{id:\"minecraft:emerald\",count:1},maxUses:12},"
                + "{buy:{id:\"minecraft:wheat\",count:20},sell:{id:\"minecraft:emerald\",count:1},maxUses:16}]}}");

        assertTrue(Leftovers.entity(villager, REMOVED, sink(new ArrayList<>()), true));

        ListTag recipes = villager.getCompoundOrEmpty("Offers").getListOrEmpty("Recipes");
        assertEquals(1, recipes.size());
        assertEquals("minecraft:wheat", recipes.getCompoundOrEmpty(0).getCompoundOrEmpty("buy").getStringOr("id", ""));
    }

    @Test
    void stacksAreKnownByTheirShape() throws CommandSyntaxException {
        assertTrue(Leftovers.isStack(TagParser.parseCompoundFully("{id:\"examplemod:ruby_block\",count:5}")));
        assertTrue(Leftovers.isStack(TagParser.parseCompoundFully("{Slot:0b,id:\"examplemod:ruby_block\",count:5,components:{}}")));
        // An item inside an item leaves its count out when it's 1
        assertTrue(Leftovers.isStack(TagParser.parseCompoundFully("{id:\"examplemod:ruby_block\"}")));
        // An attribute modifier and a hover event both have ids, but aren't stacks
        assertFalse(Leftovers.isStack(TagParser.parseCompoundFully("{id:\"examplemod:bonus\",amount:2.0d,operation:\"add_value\"}")));
        assertFalse(Leftovers.isStack(TagParser.parseCompoundFully("{action:\"show_item\",id:\"examplemod:ruby_block\",count:1}")));
        assertFalse(Leftovers.isStack(TagParser.parseCompoundFully("{id:\"examplemod:ruby_block\",count:\"5\"}")));
        assertFalse(Leftovers.isStack(TagParser.parseCompoundFully("{id:5,count:1}")));
    }

    private record Found(Kind kind, String id, int count, BlockPos pos) {
    }

    private static Leftovers.Sink sink(List<Found> found) {
        return (kind, id, count, pos) -> found.add(new Found(kind, id, count, pos));
    }

    private static int total(List<Found> found, Kind kind) {
        return found.stream().filter(f -> f.kind() == kind).mapToInt(Found::count).sum();
    }

    private static Set<String> ids(List<Found> found) {
        return found.stream().map(Found::id).collect(Collectors.toSet());
    }

    private static Leftovers.Rules rules(Predicate<String> exists, Predicate<String> namespaces) {
        return new Leftovers.Rules(exists, exists, exists, exists, namespaces);
    }

    private static CompoundTag fixture(String name) {
        try (InputStream in = LeftoversTest.class.getResourceAsStream(name)) {
            return NbtIo.readCompressed(in, NbtAccounter.unlimitedHeap());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static CompoundTag blockEntity(CompoundTag chunk, String id) {
        for (Tag tag : chunk.getListOrEmpty("block_entities")) {
            if (tag instanceof CompoundTag blockEntity && blockEntity.getStringOr("id", "").equals(id)) {
                return blockEntity;
            }
        }
        throw new AssertionError("no " + id + " in the chunk");
    }

    /** Every block in a saved chunk, by name, read the way Minecraft reads the sections. */
    private static Map<BlockPos, String> blocks(CompoundTag chunk) {
        Map<BlockPos, String> blocks = new HashMap<>();
        int chunkX = chunk.getIntOr("xPos", 0);
        int chunkZ = chunk.getIntOr("zPos", 0);
        for (Tag tag : chunk.getListOrEmpty("sections")) {
            CompoundTag section = (CompoundTag) tag;
            CompoundTag states = section.getCompoundOrEmpty("block_states");
            ListTag palette = states.getListOrEmpty("palette");
            if (palette.isEmpty()) {
                // A section saved only for its light, below or above the world
                continue;
            }
            SimpleBitStorage storage = palette.size() > 1
                    ? new SimpleBitStorage(ChunkPlaceholders.storageBits(palette.size()), 4096, states.getLongArray("data").orElseThrow())
                    : null;
            int sectionY = section.getByteOr("Y", (byte) 0);
            for (int i = 0; i < 4096; i++) {
                Tag entry = palette.get(storage == null ? 0 : storage.get(i));
                String name = entry instanceof StringTag(String value) ? value : ((CompoundTag) entry).getStringOr("id", "");
                blocks.put(new BlockPos(chunkX * 16 + (i & 15), sectionY * 16 + (i >> 8), chunkZ * 16 + ((i >> 4) & 15)), name);
            }
        }
        return blocks;
    }
}
