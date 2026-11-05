package sh.pustka.quench.impl.anneal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.function.Predicate;

import com.google.gson.JsonObject;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;

/** Runs against Minecraft's real NBT classes and Mojang's codec library, from the test classpath. */
class ItemPlaceholdersTest {
    /** A world with Example Mod removed: nothing from it is registered. */
    private static final Predicate<String> MOD_REMOVED = name -> !name.startsWith("examplemod:");
    private static final Predicate<String> MOD_INSTALLED = name -> true;

    @Test
    void removedModsItemsBecomePlaceholdersThatRememberThem() {
        CompoundTag stack = ruby(5);

        CompoundTag placeholder = ItemPlaceholders.convert(stack, MOD_REMOVED);

        assertEquals(ItemPlaceholders.PLACEHOLDER, placeholder.getStringOr("id", ""));
        assertEquals(5, placeholder.getIntOr("count", 0));
        CompoundTag components = placeholder.getCompoundOrEmpty("components");
        assertEquals(5, components.getIntOr("minecraft:max_stack_size", 0), "stacks no further than the original did");
        assertEquals("Placeholder for examplemod:ruby", components.getStringOr("minecraft:item_name", ""));
        CompoundTag expected = ruby(5);
        expected.remove("count");
        assertEquals(expected, components.getCompoundOrEmpty("minecraft:custom_data").getCompoundOrEmpty(ItemPlaceholders.ORIGINAL_ITEM),
                "the original stack, components and all, minus its count");
        assertEquals(ruby(5), stack, "the saved stack itself is left as it was");
    }

    @Test
    void placeholdersTurnBackWithTheirOwnCount() {
        CompoundTag placeholder = ItemPlaceholders.convert(ruby(5), MOD_REMOVED);
        placeholder.putInt("count", 2); // The player split the stack

        assertEquals(ruby(2), ItemPlaceholders.convert(placeholder, MOD_INSTALLED));
    }

    @Test
    void placeholdersStayWhileTheModIsStillMissing() {
        CompoundTag placeholder = ItemPlaceholders.convert(ruby(5), MOD_REMOVED);

        assertNull(ItemPlaceholders.convert(placeholder, MOD_REMOVED));
    }

    @Test
    void vanillaItemsAndInstalledModsAreLeftAlone() {
        CompoundTag diamond = new CompoundTag();
        diamond.putString("id", "minecraft:diamond");
        diamond.putInt("count", 3);

        assertNull(ItemPlaceholders.convert(diamond, name -> false), "vanilla items are Minecraft's to deal with");
        assertNull(ItemPlaceholders.convert(ruby(5), MOD_INSTALLED));
    }

    @Test
    void stacksSavedWithoutACountHoldOne() {
        CompoundTag stack = ruby(1);
        stack.remove("count");

        CompoundTag placeholder = ItemPlaceholders.convert(stack, MOD_REMOVED);

        assertEquals(1, placeholder.getIntOr("count", 0));
        assertEquals(1, placeholder.getCompoundOrEmpty("components").getIntOr("minecraft:max_stack_size", 0));
        assertEquals(1, ItemPlaceholders.convert(placeholder, MOD_INSTALLED).getIntOr("count", 0));
    }

    /** The wrapped codec converts what it reads from NBT, and leaves JSON, like a data pack's, alone. */
    @Test
    void wrappedCodecsConvertSavedNbtButNotJson() {
        MapCodec<Stack> codec = ItemPlaceholders.wrap(Stack.MAP_CODEC, MOD_REMOVED);

        Stack fromNbt = codec.codec().parse(NbtOps.INSTANCE, ruby(5)).getOrThrow();
        assertEquals(ItemPlaceholders.PLACEHOLDER, fromNbt.id());
        assertEquals(5, fromNbt.count());

        JsonObject json = new JsonObject();
        json.addProperty("id", "examplemod:ruby");
        json.addProperty("count", 5);
        assertEquals("examplemod:ruby", codec.codec().parse(JsonOps.INSTANCE, json).getOrThrow().id());

        // Writing goes through untouched, and reading the placeholder back keeps it while the mod is missing
        Tag written = codec.codec().encodeStart(NbtOps.INSTANCE, fromNbt).getOrThrow();
        assertEquals(fromNbt, codec.codec().parse(NbtOps.INSTANCE, written).getOrThrow());
        assertEquals(new Stack("examplemod:ruby", 5, ruby(5).getCompoundOrEmpty("components")),
                ItemPlaceholders.wrap(Stack.MAP_CODEC, MOD_INSTALLED).codec().parse(NbtOps.INSTANCE, written).getOrThrow());
    }

    /** In a container, the slot number shares the stack's map; it isn't part of the item. */
    @Test
    void placeholdersInContainersRememberOnlyTheItem() {
        MapCodec<Slotted> codec = RecordCodecBuilder.mapCodec(instance -> instance.group(
                Codec.BYTE.fieldOf("Slot").forGetter(Slotted::slot),
                ItemPlaceholders.wrap(Stack.MAP_CODEC, MOD_REMOVED).forGetter(Slotted::stack)
        ).apply(instance, Slotted::new));
        CompoundTag entry = ruby(5);
        entry.putByte("Slot", (byte) 7);

        Slotted read = codec.codec().parse(NbtOps.INSTANCE, entry).getOrThrow();

        assertEquals(7, read.slot());
        assertEquals(ItemPlaceholders.PLACEHOLDER, read.stack().id());
        CompoundTag expected = ruby(5);
        expected.remove("count");
        assertEquals(expected, read.stack().components().getCompoundOrEmpty("minecraft:custom_data")
                .getCompoundOrEmpty(ItemPlaceholders.ORIGINAL_ITEM));
    }

    private record Slotted(byte slot, Stack stack) {
    }

    /** A stand-in for ItemStack's codec, which needs Minecraft's registries: the same three fields. */
    private record Stack(String id, int count, CompoundTag components) {
        static final MapCodec<Stack> MAP_CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
                Codec.STRING.fieldOf("id").forGetter(Stack::id),
                Codec.INT.optionalFieldOf("count", 1).forGetter(Stack::count),
                CompoundTag.CODEC.optionalFieldOf("components", new CompoundTag()).forGetter(Stack::components)
        ).apply(instance, Stack::new));
    }

    /** A stack of a mod's item, renamed and carrying one of the mod's own components. */
    private static CompoundTag ruby(int count) {
        CompoundTag stack = new CompoundTag();
        stack.putString("id", "examplemod:ruby");
        stack.putInt("count", count);
        CompoundTag components = new CompoundTag();
        components.putString("minecraft:custom_name", "Shiny");
        components.putInt("examplemod:charge", 3);
        stack.put("components", components);
        return stack;
    }
}
