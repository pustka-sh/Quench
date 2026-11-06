package sh.pustka.quench.impl.anneal;

import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

/**
 * Finds what removed mods left in a world's saved data, and with {@code delete} removes it, for
 * {@code /quench leftovers}. A removed mod's leftovers are its blocks, items and entities: those
 * Anneal kept as placeholders, and those in chunks that haven't loaded since the mod went, which
 * would become placeholders when they do.
 * <ul>
 *   <li>Blocks turn to air, along with what they kept, such as a modded chest's contents.</li>
 *   <li>Item stacks go wherever they're saved: containers, inventories, ender chests, items
 *       inside items, and what entities hold. A stack that's a field of a list entry, such as a
 *       shulker box's {@code {slot, item}}, takes the entry with it, and an item entity goes with
 *       its item.</li>
 *   <li>Entities go, and their riders stay where they are.</li>
 * </ul>
 * It never looks inside what a placeholder keeps, or inside custom data, which belong to their
 * mods. Vanilla's own blocks, items and entities never count.
 */
final class Leftovers {
    static final String PLACEHOLDER = "quench:placeholder";
    private static final String PASSENGERS = "Passengers";
    private static final String CUSTOM_DATA = "minecraft:custom_data";
    private static final String ROOT_VEHICLE = "RootVehicle";
    private static final String ENDER_PEARLS = "ender_pearls";
    /** The fields of an item stack as 26.3 saves one, {@code Slot} being a container's. */
    private static final Set<String> STACK_FIELDS = Set.of("id", "count", "components", "Slot");
    /** An entity's riders are looked through as entities, and a placeholder's original is its mod's. */
    private static final Set<String> NOT_IN_ENTITIES = Set.of(PASSENGERS, EntityPlaceholders.ORIGINAL_ENTITY);

    enum Kind { BLOCK, ITEM, ENTITY }

    /** What a stack is to its holder: kept as it is, kept with leftovers taken out of it, or a leftover itself. */
    enum Verdict { KEEP, CHANGED, REMOVE }

    /**
     * Receives each leftover found: its kind, the missing block's, item's or entity's name, how
     * many (a stack's count, otherwise 1), and where it is, if the data says.
     */
    @FunctionalInterface
    interface Sink {
        void found(Kind kind, String id, int count, BlockPos pos);
    }

    /**
     * What counts as left behind: a block, item or entity whose name isn't registered, from one
     * of the namespaces asked about.
     */
    record Rules(Predicate<String> blockExists, Predicate<String> itemExists, Predicate<String> entityExists,
                 Predicate<String> blockEntityExists, Predicate<String> namespaces) {
        boolean block(String id) {
            return counts(id, blockExists);
        }

        boolean item(String id) {
            return counts(id, itemExists);
        }

        boolean entity(String id) {
            return counts(id, entityExists);
        }

        /**
         * Whether a saved block entity's data is looked through for leftover items: not a
         * placeholder's, and not a missing block entity's, which are their mods' to read.
         */
        boolean readable(String blockEntityId) {
            return !PLACEHOLDER.equals(blockEntityId) && (isVanilla(blockEntityId) || blockEntityExists.test(blockEntityId));
        }

        private boolean counts(String id, Predicate<String> exists) {
            return id != null && id.indexOf(':') > 0 && !isVanilla(id) && !id.equals(PLACEHOLDER)
                    && namespaces.test(namespace(id)) && !exists.test(id);
        }
    }

    private Leftovers() {
    }

    /** A chunk as saved in a dimension's region folder: its blocks, and the items in its block entities. */
    static boolean chunk(CompoundTag chunk, Rules rules, Sink sink, boolean delete) {
        int blocks = ChunkPlaceholders.leftovers(chunk, rules::block,
                (name, x, y, z) -> sink.found(Kind.BLOCK, name, 1, new BlockPos(x, y, z)), delete);
        boolean changed = delete && blocks > 0;
        ListTag blockEntities = chunk.getList("block_entities").orElse(null);
        if (blockEntities != null) {
            for (Tag tag : blockEntities) {
                if (tag instanceof CompoundTag blockEntity && rules.readable(blockEntity.getStringOr("id", ""))) {
                    changed |= blockEntity(blockEntity, rules, sink, delete);
                }
            }
        }
        return changed;
    }

    /** The items in a block entity's saved data, such as a chest's or a jukebox's. */
    static boolean blockEntity(CompoundTag blockEntity, Rules rules, Sink sink, boolean delete) {
        BlockPos pos = new BlockPos(blockEntity.getIntOr("x", 0), blockEntity.getIntOr("y", 0), blockEntity.getIntOr("z", 0));
        Walk walk = new Walk(rules, sink, delete, pos);
        walk.contents(blockEntity, Set.of());
        return walk.changed;
    }

    /** A chunk as saved in a dimension's entities folder: its entities, their riders, and what they hold. */
    static boolean entityChunk(CompoundTag chunk, Rules rules, Sink sink, boolean delete) {
        ListTag entities = chunk.getList("Entities").orElse(null);
        return entities != null && entities(entities, rules, sink, delete);
    }

    /** The items an entity's saved data holds, such as an item frame's or a villager's, not counting its riders. */
    static boolean entity(CompoundTag entity, Rules rules, Sink sink, boolean delete) {
        Walk walk = new Walk(rules, sink, delete, position(entity));
        walk.contents(entity, NOT_IN_ENTITIES);
        return walk.changed;
    }

    /** One item stack, as saved: a leftover itself, holding some, like a shulker box, or neither. */
    static Verdict stack(CompoundTag stack, Rules rules, Sink sink, boolean delete, BlockPos pos) {
        Walk walk = new Walk(rules, sink, delete, pos);
        if (walk.stack(stack)) {
            return Verdict.REMOVE;
        }
        return walk.changed ? Verdict.CHANGED : Verdict.KEEP;
    }

    /**
     * A player's saved data: inventory, equipment, ender chest, thrown ender pearls, and what the
     * player rides. A ridden leftover takes the whole ride with it, since a player's data holds
     * only the ride the player is on.
     */
    static boolean player(CompoundTag player, Rules rules, Sink sink, boolean delete) {
        Walk walk = new Walk(rules, sink, delete, null);
        walk.contents(player, Set.of(ROOT_VEHICLE, ENDER_PEARLS));
        boolean changed = walk.changed;
        ListTag pearls = player.getList(ENDER_PEARLS).orElse(null);
        if (pearls != null) {
            changed |= entities(pearls, rules, sink, delete);
        }
        CompoundTag root = player.getCompound(ROOT_VEHICLE).orElse(null);
        CompoundTag vehicle = root == null ? null : root.getCompound("Entity").orElse(null);
        if (vehicle != null) {
            ListTag ride = new ListTag();
            ride.add(vehicle);
            if (entities(ride, rules, sink, delete)) {
                changed = true;
                if (ride.size() != 1 || ride.get(0) != vehicle) {
                    player.remove(ROOT_VEHICLE);
                }
            }
        }
        return changed;
    }

    /** The missing item a saved stack is or stands in for, or null if it isn't a leftover. */
    static String leftoverItem(CompoundTag stack, Rules rules) {
        String id = stack.getString("id").orElse(null);
        if (PLACEHOLDER.equals(id)) {
            String original = stack.getCompound("components")
                    .flatMap(components -> components.getCompound(CUSTOM_DATA))
                    .flatMap(data -> data.getCompound(ItemPlaceholders.ORIGINAL_ITEM))
                    .flatMap(item -> item.getString("id"))
                    .orElse(null);
            return rules.item(original) ? original : null;
        }
        return rules.item(id) ? id : null;
    }

    /** The missing entity a saved entity is or stands in for, or null if it isn't a leftover. */
    static String leftoverEntity(CompoundTag entity, Rules rules) {
        String id = entity.getString("id").orElse(null);
        if (PLACEHOLDER.equals(id)) {
            String original = entity.getCompound(EntityPlaceholders.ORIGINAL_ENTITY).flatMap(o -> o.getString("id")).orElse(null);
            return rules.entity(original) ? original : null;
        }
        return rules.entity(id) ? id : null;
    }

    /**
     * Whether a compound is an item stack as 26.3 saves one: an id, and maybe a count, components
     * and a container's slot. A stack always saves its count, but an item inside an item, such as
     * one in a shulker box, leaves it out when it's 1.
     */
    static boolean isStack(CompoundTag tag) {
        if (!(tag.get("id") instanceof StringTag)) {
            return false;
        }
        Tag count = tag.get("count");
        Tag components = tag.get("components");
        if (count != null && !(count instanceof NumericTag) || components != null && !(components instanceof CompoundTag)) {
            return false;
        }
        for (String key : tag.keySet()) {
            if (!STACK_FIELDS.contains(key)) {
                return false;
            }
        }
        return true;
    }

    static boolean isVanilla(String name) {
        return name.startsWith("minecraft:") || name.indexOf(':') < 0;
    }

    static String namespace(String name) {
        int colon = name.indexOf(':');
        return colon < 0 ? "minecraft" : name.substring(0, colon);
    }

    /**
     * Saved entities and their riders. A deleted entity's riders take its place in the list, so
     * they stay in the world where they are, and are checked in turn.
     */
    private static boolean entities(ListTag list, Rules rules, Sink sink, boolean delete) {
        boolean changed = false;
        int i = 0;
        while (i < list.size()) {
            if (!(list.get(i) instanceof CompoundTag entity)) {
                i++;
                continue;
            }
            BlockPos pos = position(entity);
            ListTag riders = entity.getList(PASSENGERS).orElse(null);
            boolean goes;
            String leftover = leftoverEntity(entity, rules);
            if (leftover != null) {
                sink.found(Kind.ENTITY, leftover, 1, pos);
                goes = true;
            } else {
                // An item entity is its item: it goes with a leftover one
                CompoundTag item = "minecraft:item".equals(entity.getStringOr("id", "")) ? entity.getCompound("Item").orElse(null) : null;
                String leftoverItem = item == null || !isStack(item) ? null : leftoverItem(item, rules);
                if (leftoverItem != null) {
                    sink.found(Kind.ITEM, leftoverItem, Math.max(1, item.getIntOr("count", 1)), pos);
                }
                goes = leftoverItem != null;
            }
            if (goes) {
                if (delete) {
                    list.remove(i);
                    if (riders != null) {
                        for (int r = riders.size() - 1; r >= 0; r--) {
                            list.add(i, riders.get(r));
                        }
                    }
                    changed = true;
                } else {
                    if (riders != null) {
                        entities(riders, rules, sink, false);
                    }
                    i++;
                }
                continue;
            }
            Walk walk = new Walk(rules, sink, delete, pos);
            walk.contents(entity, NOT_IN_ENTITIES);
            changed |= walk.changed;
            if (riders != null) {
                changed |= entities(riders, rules, sink, delete);
            }
            i++;
        }
        return changed;
    }

    private static BlockPos position(CompoundTag entity) {
        ListTag pos = entity.getList("Pos").orElse(null);
        if (pos == null || pos.size() != 3) {
            return null;
        }
        return BlockPos.containing(pos.getDoubleOr(0, 0), pos.getDoubleOr(1, 0), pos.getDoubleOr(2, 0));
    }

    /** Looks through saved data for leftover item stacks, and with {@code delete} takes them out. */
    private static final class Walk {
        private final Rules rules;
        private final Sink sink;
        private final boolean delete;
        private final BlockPos pos;
        boolean changed;

        Walk(Rules rules, Sink sink, boolean delete, BlockPos pos) {
            this.rules = rules;
            this.sink = sink;
            this.delete = delete;
            this.pos = pos;
        }

        /** A compound's fields, except {@code skip} and custom data. */
        void contents(CompoundTag tag, Set<String> skip) {
            for (String key : List.copyOf(tag.keySet())) {
                if (skip.contains(key) || key.equals(CUSTOM_DATA)) {
                    continue;
                }
                Tag value = tag.get(key);
                if (value instanceof CompoundTag child) {
                    if (isStack(child)) {
                        if (stack(child) && delete) {
                            tag.remove(key);
                            changed = true;
                        }
                    } else {
                        contents(child, Set.of());
                    }
                } else if (value instanceof ListTag list) {
                    list(list);
                }
            }
        }

        void list(ListTag list) {
            for (int i = list.size() - 1; i >= 0; i--) {
                Tag element = list.get(i);
                boolean goes = false;
                if (element instanceof CompoundTag compound) {
                    goes = isStack(compound) ? stack(compound) : entry(compound);
                } else if (element instanceof ListTag nested) {
                    list(nested);
                }
                if (goes && delete) {
                    list.remove(i);
                    changed = true;
                }
            }
        }

        /**
         * A list entry that isn't a stack itself, such as a shulker box's {@code {slot, item}} or
         * a villager's trade: it goes if one of its own fields is a leftover stack, since the
         * entry means nothing without it.
         */
        boolean entry(CompoundTag entry) {
            boolean goes = false;
            for (String key : List.copyOf(entry.keySet())) {
                if (key.equals(CUSTOM_DATA)) {
                    continue;
                }
                Tag value = entry.get(key);
                if (value instanceof CompoundTag child) {
                    if (isStack(child)) {
                        goes |= stack(child);
                    } else {
                        contents(child, Set.of());
                    }
                } else if (value instanceof ListTag nested) {
                    list(nested);
                }
            }
            return goes;
        }

        /** Whether a stack is a leftover; if it isn't, looks through what it holds, like a bundle's contents. */
        boolean stack(CompoundTag stack) {
            String leftover = leftoverItem(stack, rules);
            if (leftover != null) {
                sink.found(Kind.ITEM, leftover, Math.max(1, stack.getIntOr("count", 1)), pos);
                return true;
            }
            stack.getCompound("components").ifPresent(components -> contents(components, Set.of()));
            return false;
        }
    }
}
