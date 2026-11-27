package sh.pustka.quench.impl.content;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.ToIntFunction;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.ToolMaterial;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.material.MapColor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.api.content.BlockBehavior;
import sh.pustka.quench.api.content.ItemBehavior;
import sh.pustka.quench.impl.Mods;
import sh.pustka.quench.launch.mod.ContentFile;
import sh.pustka.quench.launch.mod.ModLoadingException;

/**
 * Registers every mod's content files: the 26.3 adapter's half of registration. It runs once, just
 * before Minecraft's registries freeze and before any mod's main entrypoint, in mod load order and
 * each file's own order, so the result doesn't depend on which mod's code runs first.
 *
 * <p>Minecraft's own names a file uses, such as sounds, map colors and tool materials, are its
 * constants' names in lowercase, so they follow Minecraft without a list to keep up to date.
 */
public final class Content {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");

    /** Content files that couldn't be registered; the message lists every problem in the mod's files. */
    public static final class ContentException extends RuntimeException {
        private final String modId;

        ContentException(String modId, String message) {
            super(message);
            this.modId = modId;
        }

        public String modId() {
            return modId;
        }
    }

    /** Every block with a behavior, and the mod it's from, so the tick profiler can time them. */
    private static final List<Map.Entry<String, AdaptedBlock>> BLOCKS = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static final List<Map.Entry<String, AdaptedItem>> ITEMS = new java.util.concurrent.CopyOnWriteArrayList<>();

    private Content() {
    }

    /** Where the tick profiler adds up each mod's block and item behaviors: on the server, or the client. */
    public interface BehaviorTiming {
        java.util.concurrent.atomic.LongAdder counter(String modId, boolean client);
    }

    /** Times every block's and item's behavior into its mod's counters, or with null puts the plain ones back. */
    public static void time(@Nullable BehaviorTiming timing) {
        for (Map.Entry<String, AdaptedBlock> block : BLOCKS) {
            block.getValue().time(counters(timing, block.getKey()));
        }
        for (Map.Entry<String, AdaptedItem> item : ITEMS) {
            item.getValue().time(counters(timing, item.getKey()));
        }
    }

    private static TimedBehaviors.@Nullable Counters counters(@Nullable BehaviorTiming timing, String modId) {
        return timing == null ? null : new TimedBehaviors.Counters(timing.counter(modId, false), timing.counter(modId, true));
    }

    /** Registers each mod's content in turn; the first mod with problems stops it, with all of that mod's problems. */
    public static void registerAll(List<Mods.LoadedMod> mods) {
        int blocks = 0;
        int items = 0;
        for (Mods.LoadedMod mod : mods) {
            List<String> problems = new ArrayList<>();
            for (String file : mod.content()) {
                String source = mod.name() + "'s " + file;
                String json = read(mod, file);
                if (json == null) {
                    problems.add(source + " isn't in the mod; quench.mod.json names it under \"content\"");
                    continue;
                }
                ContentFile content;
                try {
                    content = ContentFile.parse(json, source);
                } catch (ModLoadingException e) {
                    problems.addAll(e.problems());
                    continue;
                }
                for (ContentFile.Block block : content.blocks()) {
                    if (register(mod, block, source, problems)) {
                        blocks++;
                        items += block.item() != null ? 1 : 0;
                    }
                }
                for (ContentFile.Item item : content.items()) {
                    items += register(mod, item, source, problems) ? 1 : 0;
                }
            }
            if (!problems.isEmpty()) {
                throw new ContentException(mod.id(), mod.name() + " (" + mod.id() + ") has content Quench can't register:\n  - "
                        + String.join("\n  - ", problems));
            }
        }
        if (blocks + items > 0) {
            LOGGER.info("Registered {} {} and {} {} from mods' content files", blocks, blocks == 1 ? "block" : "blocks", items,
                    items == 1 ? "item" : "items");
        }
    }

    private static boolean register(Mods.LoadedMod mod, ContentFile.Block def, String source, List<String> problems) {
        String where = source + ": block " + def.name();
        int before = problems.size();
        BlockBehaviour.Properties settings = BlockBehaviour.Properties.of();
        if (def.copy() != null) {
            Block copied = find(BuiltInRegistries.BLOCK, def.copy(), where + ": \"copy\"", problems);
            if (copied != null) {
                settings = BlockBehaviour.Properties.ofFullCopy(copied);
            }
        }
        if (def.hardness() != null) {
            settings.strength(def.hardness(), def.resistance());
        }
        if (def.sound() != null) {
            SoundType sound = constant(SoundType.class, SoundType.class, def.sound(), where + ": \"sound\"", problems);
            if (sound != null) {
                settings.sound(sound);
            }
        }
        if (def.color() != null) {
            MapColor color = constant(MapColor.class, MapColor.class, def.color(), where + ": \"color\"", problems);
            if (color != null) {
                settings.mapColor(color);
            }
        }
        if (def.requiresTool()) {
            settings.requiresCorrectToolForDrops();
        }
        if (def.randomTicks()) {
            settings.randomTicks();
        }
        List<Property<?>> properties = new ArrayList<>();
        Map<String, Property<?>> byName = new HashMap<>();
        for (ContentFile.Property property : def.properties()) {
            Property<?> made = property(property);
            properties.add(made);
            byName.put(property.name(), made);
        }
        ToIntFunction<BlockState> light = light(def, byName, where, problems);
        if (light != null) {
            settings.lightLevel(light);
        }
        BlockBehavior behavior = def.behavior() == null ? null : create(def.behavior(), BlockBehavior.class, where, problems);
        if (def.item() != null && def.item().behavior() != null) {
            problems.add(where + ": a block's item can't have a behavior of its own; give the block one");
        }
        if (problems.size() > before) {
            return false;
        }
        ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath(mod.id(), def.name()));
        settings.setId(key);
        Block block;
        if (properties.isEmpty() && behavior == null) {
            block = new Block(settings);
        } else {
            AdaptedBlock adapted = new AdaptedBlock(settings, properties, behavior);
            if (behavior != null) {
                BLOCKS.add(Map.entry(mod.id(), adapted));
            }
            BlockState state = adapted.defaultBlockState();
            for (Map.Entry<String, String> value : def.defaults().entrySet()) {
                state = withValue(state, byName.get(value.getKey()), value.getValue());
            }
            adapted.defaultState(state);
            block = adapted;
        }
        Registry.register(BuiltInRegistries.BLOCK, key, block);
        if (def.item() != null) {
            ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, key.identifier());
            Item.Properties itemSettings = itemSettings(def.item(), itemKey, where + "'s item", problems);
            if (itemSettings == null) {
                return false;
            }
            BlockItem item = new BlockItem(block, itemSettings.useBlockDescriptionPrefix());
            item.registerBlocks(Item.BY_BLOCK, item);
            Registry.register(BuiltInRegistries.ITEM, itemKey, item);
            place(def.item(), item, where + "'s item", problems);
        }
        return true;
    }

    private static boolean register(Mods.LoadedMod mod, ContentFile.Item def, String source, List<String> problems) {
        String where = source + ": item " + def.name();
        ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath(mod.id(), def.name()));
        int before = problems.size();
        Item.Properties settings = itemSettings(def, key, where, problems);
        ItemBehavior behavior = def.behavior() == null ? null : create(def.behavior(), ItemBehavior.class, where, problems);
        if (settings == null || problems.size() > before) {
            return false;
        }
        Item item;
        if (behavior == null) {
            item = new Item(settings);
        } else {
            AdaptedItem adapted = new AdaptedItem(settings, behavior);
            ITEMS.add(Map.entry(mod.id(), adapted));
            item = adapted;
        }
        Registry.register(BuiltInRegistries.ITEM, key, item);
        place(def, item, where, problems);
        return true;
    }

    private static Item.Properties itemSettings(ContentFile.Item def, ResourceKey<Item> key, String where, List<String> problems) {
        Item.Properties settings = new Item.Properties().setId(key);
        if (def.stack() != null) {
            settings.stacksTo(def.stack());
        }
        if (def.tool() != null) {
            ToolMaterial material = material(def.tool(), key, where, problems);
            if (material == null) {
                return null;
            }
            float damage = def.tool().damage();
            float speed = def.tool().speed();
            switch (def.tool().kind()) {
                case "axe" -> settings.axe(material, damage, speed);
                case "pickaxe" -> settings.pickaxe(material, damage, speed);
                case "shovel" -> settings.shovel(material, damage, speed);
                case "hoe" -> settings.hoe(material, damage, speed);
                default -> settings.sword(material, damage, speed);
            }
        }
        // After the tool, which sets the material's durability, so a durability of its own wins
        if (def.durability() != null) {
            settings.durability(def.durability());
        }
        if (def.fireResistant()) {
            settings.fireResistant();
        }
        if (def.rarity() != null) {
            settings.rarity(Rarity.valueOf(def.rarity().toUpperCase(Locale.ROOT)));
        }
        return settings;
    }

    private static ToolMaterial material(ContentFile.Tool tool, ResourceKey<Item> item, String where, List<String> problems) {
        if (tool.material() != null) {
            return constant(ToolMaterial.class, ToolMaterial.class, tool.material(), where + ": its tool's \"material\"", problems);
        }
        ContentFile.Material own = tool.custom();
        TagKey<Item> repair = TagKey.create(Registries.ITEM, own.repairWith() != null ? Identifier.parse(own.repairWith())
                : item.identifier().withPrefix("repairs_"));
        return new ToolMaterial(TagKey.create(Registries.BLOCK, Identifier.parse(own.incorrectFor())), own.durability(), own.speed(),
                own.attackDamageBonus(), own.enchantability(), repair);
    }

    private static void place(ContentFile.Item def, Item item, String where, List<String> problems) {
        if (def.tab() == null) {
            return;
        }
        Identifier tab = Identifier.parse(def.tab());
        if (BuiltInRegistries.CREATIVE_MODE_TAB.get(tab).isEmpty()) {
            problems.add(where + ": there's no creative tab " + tab + "; Minecraft's are such as minecraft:building_blocks and minecraft:ingredients");
            return;
        }
        CreativeTabs.place(tab, def.after() == null ? null : Identifier.parse(def.after()), item);
    }

    /**
     * A property, reusing Minecraft's own when it has one of that name and range, such as
     * {@code lit}: vanilla code that checks for its {@code lit} then sees the mod's block's too.
     */
    private static Property<?> property(ContentFile.Property def) {
        for (Field field : BlockStateProperties.class.getFields()) {
            if (!Modifier.isStatic(field.getModifiers()) || !Property.class.isAssignableFrom(field.getType())) {
                continue;
            }
            try {
                Property<?> vanilla = (Property<?>) field.get(null);
                if (!vanilla.getName().equals(def.name())) {
                    continue;
                }
                if (def.bool() && vanilla instanceof BooleanProperty) {
                    return vanilla;
                }
                if (!def.bool() && vanilla instanceof IntegerProperty integer
                        && integer.getPossibleValues().equals(java.util.stream.IntStream.rangeClosed(def.min(), def.max()).boxed().toList())) {
                    return vanilla;
                }
            } catch (IllegalAccessException e) {
                // Not one to reuse
            }
        }
        return def.bool() ? BooleanProperty.create(def.name()) : IntegerProperty.create(def.name(), def.min(), def.max());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static BlockState withValue(BlockState state, Property property, String value) {
        Optional<?> parsed = property.getValue(value);
        return state.setValue(property, (Comparable) parsed.orElseThrow());
    }

    /** The block's light by state: a constant, or levels for states that match "property=value". */
    private static ToIntFunction<BlockState> light(ContentFile.Block def, Map<String, Property<?>> byName, String where, List<String> problems) {
        if (def.light() != null) {
            int level = def.light();
            return state -> level;
        }
        if (def.lightByState().isEmpty()) {
            return null;
        }
        List<Property<?>> properties = new ArrayList<>();
        List<Object> values = new ArrayList<>();
        List<Integer> levels = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : def.lightByState().entrySet()) {
            String[] parts = entry.getKey().split("=", 2);
            Property<?> property = byName.get(parts[0]);
            Optional<?> value = property == null ? Optional.empty() : property.getValue(parts[1]);
            if (value.isEmpty()) {
                problems.add(where + ": \"light\" names " + entry.getKey() + ", but the block has no such property value");
                continue;
            }
            properties.add(property);
            values.add(value.get());
            levels.add(entry.getValue());
        }
        return state -> {
            for (int i = 0; i < properties.size(); i++) {
                if (state.getValue(properties.get(i)).equals(values.get(i))) {
                    return levels.get(i);
                }
            }
            return 0;
        };
    }

    /** One of Minecraft's constants of a type, by its field's name in lowercase, such as {@code metal} for {@code SoundType.METAL}. */
    private static <T> T constant(Class<?> owner, Class<T> type, String name, String where, List<String> problems) {
        List<String> names = new ArrayList<>();
        for (Field field : owner.getFields()) {
            if (Modifier.isStatic(field.getModifiers()) && type.isAssignableFrom(field.getType())) {
                String lowercase = field.getName().toLowerCase(Locale.ROOT);
                if (lowercase.equals(name)) {
                    try {
                        return type.cast(field.get(null));
                    } catch (IllegalAccessException e) {
                        break;
                    }
                }
                names.add(lowercase);
            }
        }
        problems.add(where + " is \"" + name + "\", which Minecraft doesn't have; it has " + (names.size() > 12
                ? String.join(", ", names.subList(0, 12)) + " and " + (names.size() - 12) + " more" : String.join(", ", names)));
        return null;
    }

    private static <T> T find(Registry<T> registry, String id, String where, List<String> problems) {
        Optional<Holder.Reference<T>> found = registry.get(Identifier.parse(id));
        if (found.isEmpty()) {
            problems.add(where + " names " + id + ", which isn't registered, or not yet: content can copy Minecraft's and earlier mods'");
            return null;
        }
        return found.get().value();
    }

    private static <T> T create(String className, Class<T> type, String where, List<String> problems) {
        try {
            Class<?> loaded = Class.forName(className, true, Content.class.getClassLoader());
            if (!type.isAssignableFrom(loaded)) {
                problems.add(where + ": " + className + " doesn't implement " + type.getSimpleName());
                return null;
            }
            return type.cast(loaded.getDeclaredConstructor().newInstance());
        } catch (ReflectiveOperationException | LinkageError e) {
            problems.add(where + ": couldn't make " + className + " (" + e + "); it needs a public constructor that takes no arguments");
            return null;
        }
    }

    /** A file from the mod's jar, or in development its folders, or null if it has none. */
    private static String read(Mods.LoadedMod mod, String file) {
        for (Path path : mod.paths()) {
            try {
                if (Files.isDirectory(path)) {
                    Path found = path.resolve(file);
                    if (Files.isRegularFile(found)) {
                        return Files.readString(found);
                    }
                } else if (Files.isRegularFile(path)) {
                    try (ZipFile zip = new ZipFile(path.toFile())) {
                        ZipEntry entry = zip.getEntry(file);
                        if (entry != null) {
                            try (InputStream in = zip.getInputStream(entry)) {
                                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                            }
                        }
                    }
                }
            } catch (IOException e) {
                LOGGER.warn("Couldn't read {} from {}", file, path, e);
            }
        }
        return null;
    }
}
