package sh.pustka.quench.impl.anneal;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.impl.Mods;
import sh.pustka.quench.impl.client.BackupToasts;

/**
 * Anneal, Quench's world safety: removing a mod never destroys a world. Patched vanilla code calls
 * in here to register the placeholder block, item and entity, to convert each chunk as it loads,
 * and to back up a world whose mod list changed; {@link ItemPlaceholders} and
 * {@link EntityPlaceholders} convert items and entities as they're read, and
 * {@link LeftoversCommand} lists and deletes what removed mods left behind.
 * {@code -Dquench.anneal=false} turns it all off, leaving vanilla's behavior: a removed mod's
 * blocks turn to air, and its items and entities vanish.
 */
public final class Anneal {
    private static final Logger LOGGER = LoggerFactory.getLogger("Anneal");
    private static final Map<String, Boolean> KNOWN_BLOCKS = new ConcurrentHashMap<>();
    private static final Map<String, Boolean> KNOWN_ITEMS = new ConcurrentHashMap<>();
    private static final Map<String, Boolean> KNOWN_ENTITIES = new ConcurrentHashMap<>();
    private static final Map<String, Boolean> KNOWN_BLOCK_ENTITIES = new ConcurrentHashMap<>();
    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();
    private static volatile boolean registered;

    private Anneal() {
    }

    /**
     * Registers the placeholder block, its block entity, the placeholder item and the placeholder
     * entity, all named {@code quench:placeholder}; called before the registries freeze.
     */
    public static void registerContent() {
        ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath("quench", "placeholder"));
        PlaceholderBlock block = Registry.register(BuiltInRegistries.BLOCK, key, new PlaceholderBlock(BlockBehaviour.Properties.of()
                .setId(key)
                .strength(-1.0F, 3600000.0F)
                .noLootTable()
                .pushReaction(PushReaction.IMMOVEABLE)));
        PlaceholderBlockEntity.type = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, key.identifier(),
                new BlockEntityType<>(PlaceholderBlockEntity::new, Set.of(block)));
        // A plain item, not the block's: placeholder blocks drop nothing, and pick-block gives nothing
        ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, key.identifier());
        Registry.register(BuiltInRegistries.ITEM, itemKey, new Item(new Item.Properties().setId(itemKey)));
        // Tracking range 0 keeps it on the server, as vanilla does for its marker
        ResourceKey<EntityType<?>> entityKey = ResourceKey.create(Registries.ENTITY_TYPE, key.identifier());
        Registry.register(BuiltInRegistries.ENTITY_TYPE, entityKey, EntityType.Builder.<PlaceholderEntity>of(PlaceholderEntity::new, MobCategory.MISC)
                .sized(0.5F, 0.5F)
                .noSummon()
                .fireImmune()
                .clientTrackingRange(0)
                .build(entityKey));
        registered = true;
    }

    /** Called by the patched {@code SerializableChunkData.parse}, before Minecraft reads the chunk. */
    public static void onChunkLoad(CompoundTag chunk) {
        if (!registered) {
            return;
        }
        try {
            ChunkPlaceholders.Result result = ChunkPlaceholders.convert(chunk, Anneal::blockExists);
            for (String namespace : result.missingNamespaces()) {
                if (REPORTED.add("missing:" + namespace)) {
                    LOGGER.warn("Keeping blocks from \"{}\", which isn't installed, as placeholders; reinstall it to get them back", namespace);
                }
            }
            if (result.restored() > 0 && REPORTED.add("restored")) {
                LOGGER.info("Turning placeholders back into blocks whose mods are installed again");
            }
            if (result.changed()) {
                LOGGER.debug("Chunk [{}, {}]: {} blocks kept as placeholders, {} restored",
                        chunk.getIntOr("xPos", 0), chunk.getIntOr("zPos", 0), result.placed(), result.restored());
            }
        } catch (RuntimeException e) {
            // Never stop a chunk from loading; it then loads the way vanilla would load it
            LOGGER.error("Couldn't check chunk [{}, {}] for blocks from removed mods; loading it as is",
                    chunk.getIntOr("xPos", 0), chunk.getIntOr("zPos", 0), e);
        }
    }

    /** Called by the patched {@code MinecraftServer.loadLevel}, before any of the world loads. */
    public static void beforeWorldLoads(MinecraftServer server, LevelStorageSource.LevelStorageAccess storage) {
        if (!registered) {
            return;
        }
        // The client keeps backups in vanilla's backups folder, beside saves. A dedicated server's
        // would be the parent of the server folder, so it keeps them in its own folder instead.
        Path backups = server.isDedicatedServer()
                ? storage.parent().getBaseDir().resolve("backups")
                : storage.parent().getBackupPath();
        WorldBackups.World world = new WorldBackups.World(storage.getLevelPath(LevelResource.ROOT).toAbsolutePath().normalize(),
                storage.getLevelId(), backups.toAbsolutePath().normalize());
        Map<String, String> mods = new TreeMap<>();
        Mods.all().forEach(mod -> mods.put(mod.id(), mod.version()));
        WorldBackups.Change change = WorldBackups.check(world, mods, LocalDateTime.now(), WorldBackups::usableSpace);
        if (change != null && !server.isDedicatedServer()) {
            if (change.backup() != null) {
                BackupToasts.show("World backed up", "Mods changed: " + change.description());
            } else {
                BackupToasts.show("World not backed up", "Mods changed (" + change.description() + "), but " + change.problem());
            }
        }
    }

    /**
     * Whether an item name is registered. Until the placeholder item is, everything counts as
     * registered, so nothing is turned into a placeholder that couldn't be read back.
     */
    static boolean itemExists(String name) {
        if (!registered) {
            return true;
        }
        return KNOWN_ITEMS.computeIfAbsent(name, n -> {
            Identifier id = Identifier.tryParse(n);
            return id != null && BuiltInRegistries.ITEM.containsKey(id);
        });
    }

    /** Like {@link #itemExists}, for entity types. */
    static boolean entityExists(String name) {
        if (!registered) {
            return true;
        }
        return KNOWN_ENTITIES.computeIfAbsent(name, n -> {
            Identifier id = Identifier.tryParse(n);
            return id != null && BuiltInRegistries.ENTITY_TYPE.containsKey(id);
        });
    }

    static boolean blockExists(String name) {
        return KNOWN_BLOCKS.computeIfAbsent(name, n -> {
            Identifier id = Identifier.tryParse(n);
            return id != null && BuiltInRegistries.BLOCK.containsKey(id);
        });
    }

    static boolean blockEntityExists(String name) {
        return KNOWN_BLOCK_ENTITIES.computeIfAbsent(name, n -> {
            Identifier id = Identifier.tryParse(n);
            return id != null && BuiltInRegistries.BLOCK_ENTITY_TYPE.containsKey(id);
        });
    }

    /** Whether Anneal is on: off, with {@code -Dquench.anneal=false}, nothing is kept, so nothing is left behind. */
    public static boolean active() {
        return registered;
    }

    /** What counts as left behind by the given namespaces, as this game's registries see it. */
    static Leftovers.Rules leftoverRules(Predicate<String> namespaces) {
        return new Leftovers.Rules(Anneal::blockExists, Anneal::itemExists, Anneal::entityExists, Anneal::blockEntityExists, namespaces);
    }
}
