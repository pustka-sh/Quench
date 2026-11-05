package sh.pustka.quench.impl.anneal;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.stream.Stream;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps items from removed mods as placeholder items, wherever a world saved them: containers,
 * inventories, item entities, and items inside other items, like a shulker box's contents. The
 * patched class initializers of {@code ItemStack} and {@code ItemStackTemplate} pass the codecs
 * Minecraft reads those with through {@link #wrap}, so each saved stack is checked just before
 * Minecraft reads it:
 * <ul>
 *   <li>a stack whose item no longer exists becomes a {@code quench:placeholder} stack of the same
 *       count, which keeps the original stack, minus its count, in its custom data;</li>
 *   <li>a placeholder whose item exists again turns back into it, with the placeholder's count, so
 *       a placeholder split in two comes back as two stacks.</li>
 * </ul>
 * Only NBT is converted, not a data pack's JSON, so a recipe naming a missing item still fails
 * as it would in vanilla. Vanilla's own items are never touched. A placeholder stacks only up to
 * the count it started with, so no stack grows past what the original item allowed.
 */
public final class ItemPlaceholders {
    public static final String PLACEHOLDER = "quench:placeholder";
    public static final String ORIGINAL_ITEM = "original_item";
    private static final Logger LOGGER = LoggerFactory.getLogger("Anneal");
    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();

    private ItemPlaceholders() {
    }

    /** Called by the patched class initializers, with the codec about to be stored in {@code MAP_CODEC}. */
    public static <A> MapCodec<A> wrap(MapCodec<A> codec) {
        return wrap(codec, Anneal::itemExists);
    }

    /** @param itemExists whether an item name, such as "examplemod:ruby", is registered */
    static <A> MapCodec<A> wrap(MapCodec<A> codec, Predicate<String> itemExists) {
        return new MapCodec<>() {
            @Override
            public <T> Stream<T> keys(DynamicOps<T> ops) {
                return codec.keys(ops);
            }

            @Override
            public <T> DataResult<A> decode(DynamicOps<T> ops, MapLike<T> input) {
                // NBT ops, plain or registry-aware, have an NBT empty value; JSON ops don't
                return codec.decode(ops, ops.empty() instanceof Tag ? convert(codec, ops, input, itemExists) : input);
            }

            @Override
            public <T> RecordBuilder<T> encode(A input, DynamicOps<T> ops, RecordBuilder<T> prefix) {
                return codec.encode(input, ops, prefix);
            }

            @Override
            public String toString() {
                return codec.toString();
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static <T> MapLike<T> convert(MapCodec<?> codec, DynamicOps<T> ops, MapLike<T> input, Predicate<String> itemExists) {
        // The usual case, a vanilla item or one whose mod is installed, costs one lookup
        if (!(input.get("id") instanceof StringTag(String id))
                || !id.equals(PLACEHOLDER) && (isVanilla(id) || itemExists.test(id))) {
            return input;
        }
        // Only the stack's own fields: a container's entry shares its map with the slot number
        CompoundTag stack = new CompoundTag();
        codec.keys(ops).forEach(key -> {
            if (key instanceof StringTag(String name) && input.get(name) instanceof Tag value) {
                stack.put(name, value);
            }
        });
        CompoundTag converted = convert(stack, itemExists);
        return converted == null ? input : ops.getMap((T) converted).result().orElse(input);
    }

    /**
     * @param stack an item stack as saved: {@code {id, count, components}}
     * @return the stack to read instead, or null to read it as it is
     */
    static CompoundTag convert(CompoundTag stack, Predicate<String> itemExists) {
        String id = stack.getString("id").orElse(null);
        if (id == null) {
            return null;
        }
        if (id.equals(PLACEHOLDER)) {
            CompoundTag original = stack.getCompound("components")
                    .flatMap(components -> components.getCompound("minecraft:custom_data"))
                    .flatMap(data -> data.getCompound(ORIGINAL_ITEM))
                    .orElse(null);
            String originalId = original == null ? null : original.getString("id").orElse(null);
            if (originalId == null || !itemExists.test(originalId)) {
                return null;
            }
            CompoundTag restored = original.copy();
            Tag count = stack.get("count");
            if (count != null) {
                restored.put("count", count.copy());
            }
            report("restored", () -> LOGGER.info("Turning placeholder items back into items whose mods are installed again"));
            return restored;
        }
        if (isVanilla(id) || itemExists.test(id)) {
            return null;
        }

        int count = stack.getIntOr("count", 1);
        CompoundTag original = stack.copy();
        original.remove("count");
        CompoundTag data = new CompoundTag();
        data.put(ORIGINAL_ITEM, original);
        CompoundTag components = new CompoundTag();
        components.put("minecraft:custom_data", data);
        components.putInt("minecraft:max_stack_size", Math.clamp(count, 1, 99));
        components.putString("minecraft:item_name", "Placeholder for " + id);
        CompoundTag placeholder = new CompoundTag();
        placeholder.putString("id", PLACEHOLDER);
        placeholder.putInt("count", count);
        placeholder.put("components", components);
        String namespace = id.substring(0, id.indexOf(':'));
        report("missing:" + namespace, () -> LOGGER.warn(
                "Keeping items from \"{}\", which isn't installed, as placeholders; reinstall it to get them back", namespace));
        return placeholder;
    }

    private static boolean isVanilla(String name) {
        return name.startsWith("minecraft:") || name.indexOf(':') < 0;
    }

    private static void report(String key, Runnable log) {
        if (REPORTED.add(key)) {
            log.run();
        }
    }
}
