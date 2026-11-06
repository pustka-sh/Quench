package sh.pustka.quench.impl.anneal;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongList;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.EntityStorage;
import net.minecraft.world.level.chunk.storage.SimpleRegionStorage;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.level.storage.LevelResource;

/**
 * The parts of a running server's world storage that {@link LeftoversCommand} works with. Most
 * are public; the few that are private to Minecraft are read reflectively, by their 26.3 names,
 * and only on the server thread.
 */
final class WorldStorage {
    private static final Pattern REGION_FILE = Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.mca");
    private static final int REGION_CHUNKS = 32 * 32;

    /** Whether a chunk's entities are in memory, being read, or only saved. */
    enum EntityChunk { SAVED, LOADING, LOADED }

    private WorldStorage() {
    }

    /** The level's folder, holding its {@code region} and {@code entities} folders. */
    static Path folder(MinecraftServer server, ServerLevel level) {
        return DimensionType.getStorageFolder(level.dimension(), server.getWorldPath(LevelResource.ROOT));
    }

    /**
     * Every chunk position saved in a folder of region files, from each file's header, which
     * holds a nonzero location for each saved chunk. Only reads, so it's safe while the server
     * writes; a chunk saved for the first time meanwhile may be missed.
     */
    static LongList savedChunks(Path folder) throws IOException {
        LongList positions = new LongArrayList();
        if (!Files.isDirectory(folder)) {
            return positions;
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "r.*.mca")) {
            for (Path file : files) {
                Matcher name = REGION_FILE.matcher(file.getFileName().toString());
                if (!name.matches()) {
                    continue;
                }
                int regionX = Integer.parseInt(name.group(1));
                int regionZ = Integer.parseInt(name.group(2));
                ByteBuffer header = ByteBuffer.allocate(REGION_CHUNKS * 4);
                try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
                    while (header.hasRemaining() && channel.read(header) > 0) {
                        // Keep reading until the header is in
                    }
                }
                header.flip();
                for (int i = 0; i < REGION_CHUNKS && header.remaining() >= 4; i++) {
                    if (header.getInt() != 0) {
                        positions.add(ChunkPos.pack(regionX * 32 + (i & 31), regionZ * 32 + (i >> 5)));
                    }
                }
            }
        }
        return positions;
    }

    /** The level's storage for entities, which Minecraft keeps apart from its chunks since 1.17. */
    static SimpleRegionStorage entities(ServerLevel level) {
        Object manager = Fields.get(Fields.ENTITY_MANAGER, level);
        return (SimpleRegionStorage) Fields.get(Fields.ENTITY_REGIONS, Fields.get(Fields.PERMANENT_STORAGE, manager));
    }

    /**
     * Whether a chunk is in memory in any form: loaded, loading, or waiting to be saved and
     * unloaded. Call on the server thread.
     */
    static boolean chunkInMemory(ChunkMap chunks, long pos) {
        return chunks.getUpdatingChunkIfPresent(pos) != null
                || ((Long2ObjectMap<?>) Fields.get(Fields.PENDING_UNLOADS, chunks)).containsKey(pos);
    }

    /** Where a chunk's entities are. Call on the server thread. */
    static EntityChunk entityChunk(ServerLevel level, long pos) {
        Object manager = Fields.get(Fields.ENTITY_MANAGER, level);
        Object status = ((Long2ObjectMap<?>) Fields.get(Fields.CHUNK_LOAD_STATUSES, manager)).get(pos);
        String name = status instanceof Enum<?> value ? value.name() : "FRESH";
        return switch (name) {
            case "LOADED" -> EntityChunk.LOADED;
            case "PENDING" -> EntityChunk.LOADING;
            default -> EntityChunk.SAVED;
        };
    }

    /** The context Minecraft upgrades the level's saved chunks from older versions with. */
    static CompoundTag chunkFixContext(ServerLevel level) {
        return ChunkMap.getChunkDataFixContextTag(level.dimension(), level.getChunkSource().getGenerator().getTypeNameForDataFixer());
    }

    static int currentDataVersion() {
        return SharedConstants.getCurrentVersion().dataVersion().version();
    }

    /** Looked up when first needed, so a version without one fails the command, not the game. */
    private static final class Fields {
        static final Field ENTITY_MANAGER = field(ServerLevel.class, "entityManager");
        static final Field PERMANENT_STORAGE = field(PersistentEntitySectionManager.class, "permanentStorage");
        static final Field CHUNK_LOAD_STATUSES = field(PersistentEntitySectionManager.class, "chunkLoadStatuses");
        static final Field ENTITY_REGIONS = field(EntityStorage.class, "simpleRegionStorage");
        static final Field PENDING_UNLOADS = field(ChunkMap.class, "pendingUnloads");

        private static Field field(Class<?> owner, String name) {
            try {
                Field field = owner.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (ReflectiveOperationException | RuntimeException e) {
                throw new IllegalStateException("Minecraft's " + owner.getSimpleName() + "." + name + " isn't there to read", e);
            }
        }

        static Object get(Field field, Object owner) {
            try {
                return field.get(owner);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("Couldn't read Minecraft's " + field.getName(), e);
            }
        }
    }
}
