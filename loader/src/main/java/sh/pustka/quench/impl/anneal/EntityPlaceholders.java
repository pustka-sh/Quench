package sh.pustka.quench.impl.anneal;

import java.util.List;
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
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntitySpawnRequest;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.ValueInput;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps entities from removed mods as {@link PlaceholderEntity placeholders}. Minecraft creates
 * every saved entity, in a chunk, as a player's vehicle or as a passenger, through
 * {@code EntityType.create(ValueInput, Level, EntitySpawnRequest)}; the patched method first asks
 * {@link #onEntityLoad} which data to create it from:
 * <ul>
 *   <li>an entity whose type no longer exists becomes a placeholder at the same spot, with the
 *       same UUID, keeping the original's saved data;</li>
 *   <li>a placeholder whose type exists again turns back into it, where the placeholder was.</li>
 * </ul>
 * Riders aren't part of either: Minecraft loads them from the entity's own saved data after
 * creating it, so they ride the placeholder while the mod is missing, and the original again
 * once it's back. Only entities loading from saved data count, not spawners or commands, and
 * vanilla's own entities are never touched.
 */
public final class EntityPlaceholders {
    public static final String PLACEHOLDER = "quench:placeholder";
    public static final String ORIGINAL_ENTITY = "original_entity";
    private static final Logger LOGGER = LoggerFactory.getLogger("Anneal");
    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();
    /** Where the entity is: copied to a placeholder from the original, and back again. */
    private static final List<String> PLACE = List.of("Pos", "Rotation");

    /** Reads an input's whole saved map, whatever is in it. */
    private static final MapCodec<CompoundTag> WHOLE = new MapCodec<>() {
        @Override
        public <T> Stream<T> keys(DynamicOps<T> ops) {
            return Stream.empty();
        }

        @Override
        public <T> DataResult<CompoundTag> decode(DynamicOps<T> ops, MapLike<T> input) {
            CompoundTag tag = new CompoundTag();
            input.entries().forEach(entry -> {
                if (entry.getFirst() instanceof StringTag(String key) && entry.getSecond() instanceof Tag value) {
                    tag.put(key, value);
                }
            });
            return DataResult.success(tag);
        }

        @Override
        public <T> RecordBuilder<T> encode(CompoundTag input, DynamicOps<T> ops, RecordBuilder<T> prefix) {
            throw new UnsupportedOperationException("Only for reading");
        }
    };

    private EntityPlaceholders() {
    }

    /**
     * Called at the start of the patched {@code EntityType.create}, with its arguments.
     *
     * @return the data to create the entity from: {@code input} itself, or a placeholder's or an
     *         original's in its place
     */
    // ValueInput.read(MapCodec) is deprecated, but it's the only way to read an input's whole map,
    // and a placeholder must keep everything the entity saved
    @SuppressWarnings("deprecation")
    public static ValueInput onEntityLoad(ValueInput input, Level level, EntitySpawnRequest request) {
        if (request.reason() != EntitySpawnReason.LOAD) {
            return input;
        }
        String id = input.getString("id").orElse(null);
        if (id == null || !id.equals(PLACEHOLDER) && (isVanilla(id) || Anneal.entityExists(id))) {
            return input;
        }
        try {
            CompoundTag saved = input.read(WHOLE).orElse(null);
            CompoundTag replacement = saved == null ? null
                    : id.equals(PLACEHOLDER) ? restore(saved, Anneal::entityExists) : placeholderFor(saved);
            if (replacement == null) {
                return input;
            }
            if (id.equals(PLACEHOLDER)) {
                report("restored", () -> LOGGER.info("Turning placeholder entities back into entities whose mods are installed again"));
            } else {
                String namespace = id.substring(0, id.indexOf(':'));
                report("missing:" + namespace, () -> LOGGER.warn(
                        "Keeping entities from \"{}\", which isn't installed, as placeholders; reinstall it to get them back", namespace));
            }
            return TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), replacement);
        } catch (RuntimeException e) {
            // Never stop an entity from loading; it then loads the way vanilla would load it
            LOGGER.error("Couldn't check entity {} for a removed mod; loading it as is", id, e);
            return input;
        }
    }

    /** The placeholder to load instead of an entity whose type isn't registered. */
    static CompoundTag placeholderFor(CompoundTag entity) {
        CompoundTag original = entity.copy();
        // Riders load from the saved entity itself and are saved with the placeholder, so the
        // original keeps no second copy of them
        original.remove("Passengers");
        CompoundTag placeholder = new CompoundTag();
        placeholder.putString("id", PLACEHOLDER);
        copy(entity, placeholder, PLACE);
        copy(entity, placeholder, List.of("UUID"));
        placeholder.put(ORIGINAL_ENTITY, original);
        return placeholder;
    }

    /**
     * The original entity to load instead of a placeholder, at the placeholder's place, or null
     * if its type still isn't registered.
     */
    static CompoundTag restore(CompoundTag placeholder, Predicate<String> entityExists) {
        CompoundTag original = placeholder.getCompound(ORIGINAL_ENTITY).orElse(null);
        String id = original == null ? null : original.getString("id").orElse(null);
        if (id == null || !entityExists.test(id)) {
            return null;
        }
        CompoundTag restored = original.copy();
        copy(placeholder, restored, PLACE);
        return restored;
    }

    private static void copy(CompoundTag from, CompoundTag to, List<String> keys) {
        for (String key : keys) {
            Tag value = from.get(key);
            if (value != null) {
                to.put(key, value.copy());
            }
        }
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
