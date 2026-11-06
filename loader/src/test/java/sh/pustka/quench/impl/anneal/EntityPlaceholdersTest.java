package sh.pustka.quench.impl.anneal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import org.junit.jupiter.api.Test;

/** Runs against Minecraft's real NBT classes, from the test classpath. */
class EntityPlaceholdersTest {
    @Test
    void removedModsEntitiesBecomePlaceholdersThatRememberThem() {
        CompoundTag marker = marker();

        CompoundTag placeholder = EntityPlaceholders.placeholderFor(marker);

        assertEquals(EntityPlaceholders.PLACEHOLDER, placeholder.getStringOr("id", ""));
        assertEquals(marker.get("Pos"), placeholder.get("Pos"));
        assertEquals(marker.get("Rotation"), placeholder.get("Rotation"));
        assertEquals(marker.get("UUID"), placeholder.get("UUID"), "keeps its UUID, so whatever pointed at it still does");
        CompoundTag expected = marker();
        expected.remove("Passengers");
        assertEquals(expected, placeholder.getCompoundOrEmpty(EntityPlaceholders.ORIGINAL_ENTITY),
                "everything but its riders, who ride the placeholder instead");
        assertFalse(placeholder.contains("Passengers"), "Minecraft loads riders from the saved entity, not from this");
        assertEquals(marker(), marker, "the saved entity itself is left as it was");
    }

    @Test
    void placeholdersTurnBackWhereTheyAre() {
        CompoundTag placeholder = EntityPlaceholders.placeholderFor(marker());
        placeholder.put("Pos", doubles(5.5, 70, -3.5)); // Moved with /tp while the mod was missing

        CompoundTag restored = EntityPlaceholders.restore(placeholder, name -> true);

        CompoundTag expected = marker();
        expected.remove("Passengers");
        expected.put("Pos", doubles(5.5, 70, -3.5));
        assertEquals(expected, restored);
    }

    @Test
    void placeholdersStayWhileTheModIsStillMissing() {
        CompoundTag placeholder = EntityPlaceholders.placeholderFor(marker());

        assertNull(EntityPlaceholders.restore(placeholder, name -> !name.startsWith("examplemod:")));
    }

    @Test
    void placeholdersWithoutAnOriginalStay() {
        CompoundTag placeholder = new CompoundTag();
        placeholder.putString("id", EntityPlaceholders.PLACEHOLDER);

        assertNull(EntityPlaceholders.restore(placeholder, name -> true));
    }

    /** A mod's entity, saved with a value of its own and an armor stand riding it. */
    private static CompoundTag marker() {
        CompoundTag entity = new CompoundTag();
        entity.putString("id", "examplemod:ruby_marker");
        entity.put("Pos", doubles(0.5, 103, 0.5));
        ListTag rotation = new ListTag();
        rotation.add(FloatTag.valueOf(90));
        rotation.add(FloatTag.valueOf(0));
        entity.put("Rotation", rotation);
        entity.putIntArray("UUID", new int[] {1, 2, 3, 4});
        entity.putInt("Charge", 7);
        CompoundTag rider = new CompoundTag();
        rider.putString("id", "minecraft:armor_stand");
        ListTag passengers = new ListTag();
        passengers.add(rider);
        entity.put("Passengers", passengers);
        return entity;
    }

    private static ListTag doubles(double x, double y, double z) {
        ListTag list = new ListTag();
        list.add(DoubleTag.valueOf(x));
        list.add(DoubleTag.valueOf(y));
        list.add(DoubleTag.valueOf(z));
        return list;
    }
}
