// Changed for Quench: chunks are worked out on Quench's worker threads, from snapshots taken on the
// client's thread, rather than on a pool of Light Overlay's own reading the live world, and the
// results come back to the client's thread. Spawn checks use a zombie's rules through the API rather
// than an entity type made up with Unsafe. Chunks aren't picked by whether they're in view, since the
// API has no view frustum. A chunk that changes while it's worked out is worked out again.
package me.shedaniel.lightoverlay.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.QTag;
import sh.pustka.quench.api.block.QBlock;
import sh.pustka.quench.api.block.QBlockState;
import sh.pustka.quench.api.client.QClient;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.work.Workers;
import sh.pustka.quench.api.world.QDirection;
import sh.pustka.quench.api.world.QPos;
import sh.pustka.quench.api.world.QWorld;
import sh.pustka.quench.api.world.WorldSnapshot;

import java.util.*;

public class LightOverlayTicker {
    private static final Logger LOGGER = LoggerFactory.getLogger("Light Overlay");
    /** Whose spawn rules a block must allow: any monster's, which upstream's made-up entity type stands for. */
    private static final QId SPAWN_TESTER = QId.of("minecraft", "zombie");
    private static final QTag<QBlock> RAILS = QTag.block("minecraft:rails");
    private static final QId MUSHROOM_FIELDS = QId.of("minecraft", "mushroom_fields");

    private long ticks = 0;
    // All used on the client's thread only: the workers hand their results back to it
    public final Set<CubicChunkPos> POS = new HashSet<>();
    public final Set<CubicChunkPos> CALCULATING_POS = new HashSet<>();
    /** Not upstream's: chunks that changed while they were worked out, from snapshots taken before. */
    private final Set<CubicChunkPos> CHANGED_POS = new HashSet<>();
    public final Map<CubicChunkPos, ChunkData> CHUNK_MAP = new HashMap<>();
    /** Jobs on the workers, which upstream counts as its pool's queue. */
    private int jobs;
    /** Counts up each time the overlay is cleared, so results worked out before are dropped. */
    private int generation;

    public void queueChunk(CubicChunkPos pos) {
        if (LightOverlay.enabled && LightOverlay.caching && !CALCULATING_POS.contains(pos)) {
            POS.add(pos);
        }
    }

    /** A chunk's blocks or light changed: it's worked out again, after the snapshot of it being worked out now if there is one. */
    public void chunkChanged(CubicChunkPos pos) {
        if (LightOverlay.enabled && LightOverlay.caching) {
            if (CALCULATING_POS.contains(pos)) {
                CHANGED_POS.add(pos);
            } else {
                POS.add(pos);
            }
        }
    }

    public void tick(QClient client) {
        while (LightOverlay.enableOverlay.wasPressed())
            LightOverlay.enabled = !LightOverlay.enabled;

        try {
            ticks++;
            QPlayer player = client.player().orElse(null);
            QWorld world = client.world().orElse(null);
            if (player == null || world == null || !LightOverlay.enabled) {
                POS.clear();
                CALCULATING_POS.clear();
                CHANGED_POS.clear();
                CHUNK_MAP.clear();
                generation++;
            } else {
                if (!LightOverlay.caching) {
                    CALCULATING_POS.clear();
                    POS.clear();
                    CHUNK_MAP.clear();
                    QPos playerPos = player.blockPos();
                    int reach = LightOverlay.reach;
                    // One snapshot of the whole reach, and the blocks below it, worked out right here
                    WorldSnapshot area = world.snapshot(playerPos.offset(-reach, -reach - 1, -reach), playerPos.offset(reach, reach, reach));
                    ChunkData chunkData = new ChunkData();
                    for (int y = playerPos.y() - reach; y <= playerPos.y() + reach; y++) {
                        for (int x = playerPos.x() - reach; x <= playerPos.x() + reach; x++) {
                            for (int z = playerPos.z() - reach; z <= playerPos.z() + reach; z++) {
                                calculate(x, y, z, area, chunkData);
                            }
                        }
                    }
                    CHUNK_MAP.put(new CubicChunkPos(0, 0, 0), chunkData);
                } else {
                    var height = (int) Math.ceil((world.maxY() - world.minY() + 1) / 32.0);
                    var start = Math.floorDiv(world.minY(), 32);
                    int playerPosX = ((int) player.x()) >> 4;
                    int playerPosY = ((int) player.y()) >> 5;
                    int playerPosZ = ((int) player.z()) >> 4;
                    var chunkRange = LightOverlay.getChunkRange();
                    for (int chunkX = playerPosX - chunkRange; chunkX <= playerPosX + chunkRange; chunkX++) {
                        for (int chunkY = Math.max(playerPosY - Math.max(1, chunkRange >> 1), start); chunkY <= playerPosY + Math.max(1, chunkRange >> 1) && chunkY <= start + height; chunkY++) {
                            for (int chunkZ = playerPosZ - chunkRange; chunkZ <= playerPosZ + chunkRange; chunkZ++) {
                                if (Math.abs(chunkX - playerPosX) > chunkRange || Math.abs(chunkY - playerPosY) > chunkRange || Math.abs(chunkZ - playerPosZ) > chunkRange)
                                    continue;
                                CubicChunkPos chunkPos = new CubicChunkPos(chunkX, chunkY, chunkZ);
                                if (!CHUNK_MAP.containsKey(chunkPos))
                                    queueChunk(chunkPos);
                            }
                        }
                    }
                    for (int p = 0; p < 3; p++) {
                        if (jobs >= Runtime.getRuntime().availableProcessors()) break;
                        double d1 = Double.MAX_VALUE, d2 = Double.MAX_VALUE, d3 = Double.MAX_VALUE;
                        CubicChunkPos c1 = null, c2 = null, c3 = null;
                        Iterator<CubicChunkPos> iterator = POS.iterator();
                        while (iterator.hasNext()) {
                            CubicChunkPos pos = iterator.next();
                            if (Math.abs(pos.x - playerPosX) > chunkRange || Math.abs(pos.y - playerPosY) > Math.max(1, chunkRange >> 1) || Math.abs(pos.z - playerPosZ) > chunkRange || CALCULATING_POS.contains(pos)) {
                                iterator.remove();
                            } else {
                                int dx = Math.abs(pos.x - playerPosX);
                                int dy = Math.abs(pos.y - playerPosY) << 1;
                                int dz = Math.abs(pos.z - playerPosZ);
                                double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
                                if (distance < d1) {
                                    d3 = d2;
                                    d2 = d1;
                                    d1 = distance;
                                    c3 = c2;
                                    c2 = c1;
                                    c1 = pos;
                                } else if (distance < d2) {
                                    d3 = d2;
                                    d2 = distance;
                                    c3 = c2;
                                    c2 = pos;
                                } else if (distance < d3) {
                                    d3 = distance;
                                    c3 = pos;
                                }
                            }
                        }
                        if (c1 != null) {
                            List<CubicChunkPos> batch = new ArrayList<>(3);
                            batch.add(c1);
                            if (c2 != null) {
                                batch.add(c2);
                                if (c3 != null) {
                                    batch.add(c3);
                                }
                            }
                            for (CubicChunkPos pos : batch) {
                                CALCULATING_POS.add(pos);
                                POS.remove(pos);
                            }
                            submit(world, batch);
                        }
                    }
                    if (ticks % 50 == 0) {
                        CHUNK_MAP.entrySet().removeIf(entry -> Math.abs(entry.getKey().x - playerPosX) > chunkRange * 2 || Math.abs(entry.getKey().y - playerPosY) > chunkRange * 2 || Math.abs(entry.getKey().z - playerPosZ) > chunkRange * 2);
                    }
                }
            }
        } catch (Throwable throwable) {
            LOGGER.error("Light Overlay's tick failed", throwable);
        }
    }

    /**
     * Snapshots of the chunks, and the blocks under them, here on the client's thread, which the
     * world belongs to; they're worked out on a worker and come back to this thread.
     */
    private void submit(QWorld world, List<CubicChunkPos> batch) {
        List<WorldSnapshot> areas = new ArrayList<>(batch.size());
        for (CubicChunkPos pos : batch) {
            areas.add(world.snapshot(QPos.of(pos.getMinBlockX(), pos.getMinBlockY() - 1, pos.getMinBlockZ()),
                    QPos.of(pos.getMaxBlockX(), pos.getMaxBlockY(), pos.getMaxBlockZ())));
        }
        int submittedIn = generation;
        jobs++;
        Workers.submit(() -> {
            List<ChunkData> results = new ArrayList<>(batch.size());
            for (int i = 0; i < batch.size(); i++) {
                results.add(calculateChunk(batch.get(i), areas.get(i)));
            }
            return results;
        }).thenOnMain(results -> {
            jobs--;
            if (submittedIn != generation) {
                return;
            }
            for (int i = 0; i < batch.size(); i++) {
                CubicChunkPos pos = batch.get(i);
                CALCULATING_POS.remove(pos);
                CHUNK_MAP.put(pos, results.get(i));
                if (CHANGED_POS.remove(pos)) {
                    POS.add(pos);
                }
            }
        }).onFailure(throwable -> {
            jobs--;
            LOGGER.error("Light Overlay couldn't work out {}", batch, throwable);
            if (submittedIn == generation) {
                batch.forEach(CALCULATING_POS::remove);
            }
        });
    }

    /** On a worker: a chunk's crosses, or its light levels, from its snapshot. */
    private static ChunkData calculateChunk(CubicChunkPos chunkPos, WorldSnapshot world) {
        ChunkData chunkData = new ChunkData();
        for (int y = chunkPos.getMinBlockY(); y <= chunkPos.getMaxBlockY(); y++) {
            for (int x = chunkPos.getMinBlockX(); x <= chunkPos.getMaxBlockX(); x++) {
                for (int z = chunkPos.getMinBlockZ(); z <= chunkPos.getMaxBlockZ(); z++) {
                    calculate(x, y, z, world, chunkData);
                }
            }
        }
        return chunkData;
    }

    /**
     * One position's cross or light level, with the height it's drawn at. Upstream's renderer reads
     * that height from the live world as it draws; the API has no shapes there, so it's read here.
     */
    private static void calculate(int x, int y, int z, WorldSnapshot world, ChunkData chunkData) {
        if (LightOverlay.showNumber) {
            int level = getCrossLevel(x, y, z, world);
            if (level >= 0) {
                // On top of the block below's outline
                double below = world.shapeHeight(x, y - 1, z);
                chunkData.add(x, y, z, (byte) level, below > 0 ? (float) (y - 1 + below) : y);
            }
        } else {
            byte type = getCrossType(x, y, z, world);
            if (type != LightOverlay.CROSS_NONE) {
                // On top of the outline of what's there, such as a layer of snow
                chunkData.add(x, y, z, type, (float) (y + world.shapeHeight(x, y, z)));
            }
        }
    }

    public static byte getCrossType(int x, int y, int z, WorldSnapshot world) {
        QBlockState blockUpperState = world.blockState(x, y, z);
        if (!LightOverlay.underwater && blockUpperState.hasFluid())
            return LightOverlay.CROSS_NONE;
        // Check if the outline is full
        if (world.isFaceFull(x, y, z, QDirection.UP))
            return LightOverlay.CROSS_NONE;
        // TODO: Not to hard code no redstone
        if (blockUpperState.isPowerSource())
            return LightOverlay.CROSS_NONE;
        // Check if the collision has a bump
        if (world.collisionHeight(x, y, z) > 0)
            return LightOverlay.CROSS_NONE;
        if (blockUpperState.is(RAILS))
            return LightOverlay.CROSS_NONE;
        // Check block state allow spawning (excludes bedrock and barriers automatically)
        if (!world.canSpawnOn(x, y - 1, z, SPAWN_TESTER))
            return LightOverlay.CROSS_NONE;
        if (!LightOverlay.mushroom && isMushroom(world.biome(x, y, z)))
            return LightOverlay.CROSS_NONE;
        int blockLightLevel = world.blockLight(x, y, z);
        int skyLightLevel = world.skyLight(x, y, z);
        if (blockLightLevel > LightOverlay.higherCrossLevel)
            return LightOverlay.CROSS_NONE;
        if (skyLightLevel > LightOverlay.higherCrossLevel)
            return LightOverlay.higherCross;
        return LightOverlay.lowerCrossLevel >= 0 && blockLightLevel > LightOverlay.lowerCrossLevel ?
                LightOverlay.lowerCross : LightOverlay.CROSS_RED;
    }

    /** Upstream's Fabric version also counts biomes in the {@code c:is_mushroom} tag; the API has no biome tags. */
    private static boolean isMushroom(QId biome) {
        return MUSHROOM_FIELDS.equals(biome);
    }

    public static int getCrossLevel(int x, int y, int z, WorldSnapshot world) {
        QBlockState blockBelowState = world.blockState(x, y - 1, z);
        QBlockState blockUpperState = world.blockState(x, y, z);
        if (!LightOverlay.underwater && blockUpperState.hasFluid())
            return -1;
        if (blockBelowState.hasFluid())
            return -1;
        if (blockBelowState.isAir())
            return -1;
        if (world.isFaceFull(x, y, z, QDirection.DOWN))
            return -1;
        return world.blockLight(x, y, z);
    }

    /**
     * Not upstream's, which keeps a map from each position to its cross: one chunk's crosses or light
     * levels, with where each is drawn, in arrays the renderer reads each tick.
     */
    public static final class ChunkData {
        int size;
        int[] xs = new int[16];
        int[] ys = new int[16];
        int[] zs = new int[16];
        byte[] values = new byte[16];
        float[] tops = new float[16];

        void add(int x, int y, int z, byte value, float top) {
            if (size == xs.length) {
                int grown = size * 2;
                xs = Arrays.copyOf(xs, grown);
                ys = Arrays.copyOf(ys, grown);
                zs = Arrays.copyOf(zs, grown);
                values = Arrays.copyOf(values, grown);
                tops = Arrays.copyOf(tops, grown);
            }
            xs[size] = x;
            ys[size] = y;
            zs[size] = z;
            values[size] = value;
            tops[size] = top;
            size++;
        }
    }
}
