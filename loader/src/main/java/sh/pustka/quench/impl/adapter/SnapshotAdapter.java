package sh.pustka.quench.impl.adapter;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.lighting.LayerLightEventListener;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.shapes.VoxelShape;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.block.QBlockState;
import sh.pustka.quench.api.world.QDirection;
import sh.pustka.quench.api.world.QPos;
import sh.pustka.quench.api.world.QWorld;
import sh.pustka.quench.api.world.WorldSnapshot;

/**
 * World snapshots: each 16-block section in the area copied whole, its blocks and biomes with
 * Minecraft's own {@code PalettedContainer.copy}, which copies the packed array, and its light
 * layers as stored. A snapshot is also a {@code BlockGetter}, Minecraft's read-only view of blocks,
 * so its own shape and spawn rules can run on it from any thread.
 */
public final class SnapshotAdapter {
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    private SnapshotAdapter() {
    }

    public static WorldSnapshot take(QWorld world, QPos from, QPos to) {
        Level level = WorldAdapter.vanilla(world);
        boolean onThread = level instanceof ServerLevel server ? server.getServer().isSameThread() : ClientThread.isOn();
        if (!onThread) {
            throw new IllegalStateException("Take a world snapshot on the world's own thread: the server thread, or the client's");
        }
        int minX = Math.min(from.x(), to.x());
        int minY = Math.max(Math.min(from.y(), to.y()), level.getMinY());
        int minZ = Math.min(from.z(), to.z());
        int maxX = Math.max(from.x(), to.x());
        int maxY = Math.min(Math.max(from.y(), to.y()), level.getMaxY());
        int maxZ = Math.max(from.z(), to.z());
        return new Snapshot(level, minX, minY, minZ, maxX, maxY, maxZ);
    }

    /** Whether this is the client's main thread; only asked on the client, whose classes a server lacks. */
    private static final class ClientThread {
        static boolean isOn() {
            return net.minecraft.client.Minecraft.getInstance().isSameThread();
        }
    }

    private static final class Snapshot implements WorldSnapshot, BlockGetter {
        private final int minX;
        private final int minY;
        private final int minZ;
        private final int maxX;
        private final int maxY;
        private final int maxZ;
        private final int minSectionX;
        private final int minSectionY;
        private final int minSectionZ;
        private final int sizeX;
        private final int sizeY;
        private final int sizeZ;
        private final PalettedContainer<BlockState>[] states;
        private final PalettedContainer<Holder<Biome>>[] biomes;
        /** Blends biomes where they meet, as the world's own does, from the copied ones. */
        private final BiomeManager biomeManager;
        /** For biome cells in chunks that weren't loaded. */
        private final Holder<Biome> unknownBiome;
        private final int levelMinY;
        private final int levelHeight;
        private final DataLayer[] blockLight;
        /** For a section with no sky light of its own, the nearest one above that has some, as the light engine reads it. */
        private final DataLayer[] skyLight;
        private final boolean[] skyFromAbove;

        @SuppressWarnings("unchecked")
        Snapshot(Level level, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxY = maxY;
            this.maxZ = maxZ;
            minSectionX = SectionPos.blockToSectionCoord(minX);
            minSectionY = SectionPos.blockToSectionCoord(minY);
            minSectionZ = SectionPos.blockToSectionCoord(minZ);
            sizeX = SectionPos.blockToSectionCoord(maxX) - minSectionX + 1;
            sizeY = Math.max(0, SectionPos.blockToSectionCoord(maxY) - minSectionY + 1);
            sizeZ = SectionPos.blockToSectionCoord(maxZ) - minSectionZ + 1;
            int count = sizeX * sizeY * sizeZ;
            states = new PalettedContainer[count];
            biomes = new PalettedContainer[count];
            blockLight = new DataLayer[count];
            skyLight = new DataLayer[count];
            skyFromAbove = new boolean[count];
            LayerLightEventListener blocks = level.getLightEngine().getLayerListener(LightLayer.BLOCK);
            LayerLightEventListener sky = level.getLightEngine().getLayerListener(LightLayer.SKY);
            for (int sx = 0; sx < sizeX; sx++) {
                for (int sz = 0; sz < sizeZ; sz++) {
                    LevelChunk chunk = level.getChunkSource().getChunkNow(minSectionX + sx, minSectionZ + sz);
                    if (chunk == null) {
                        continue;
                    }
                    for (int sy = 0; sy < sizeY; sy++) {
                        int sectionY = minSectionY + sy;
                        int index = index(sx, sy, sz);
                        LevelChunkSection section = chunk.getSection(sectionY - level.getMinSectionY());
                        states[index] = section.getStates().copy();
                        biomes[index] = section.getBiomes().copy();
                        SectionPos pos = SectionPos.of(minSectionX + sx, sectionY, minSectionZ + sz);
                        DataLayer light = blocks.getDataLayerData(pos);
                        blockLight[index] = light == null ? null : light.copy();
                        DataLayer skyHere = sky.getDataLayerData(pos);
                        if (skyHere != null) {
                            skyLight[index] = skyHere.copy();
                        } else {
                            // Light falls straight through a section with none stored: it's the bottom of the nearest one above
                            for (int above = sectionY + 1; above <= level.getMaxSectionY() && skyLight[index] == null; above++) {
                                DataLayer found = sky.getDataLayerData(SectionPos.of(pos.x(), above, pos.z()));
                                if (found != null) {
                                    skyLight[index] = found.copy();
                                    skyFromAbove[index] = true;
                                }
                            }
                        }
                    }
                }
            }
            levelMinY = level.getMinY();
            levelHeight = level.getHeight();
            unknownBiome = level.registryAccess().lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS);
            biomeManager = level.getBiomeManager().withDifferentSource(this::noiseBiome);
        }

        private int index(int sx, int sy, int sz) {
            return (sx * sizeY + sy) * sizeZ + sz;
        }

        /** A 4-block biome cell as its chunk keeps it; cells outside the copied sections take the nearest inside. */
        private Holder<Biome> noiseBiome(int quartX, int quartY, int quartZ) {
            if (sizeY == 0) {
                return unknownBiome;
            }
            int x = Math.clamp(quartX, minSectionX * 4, (minSectionX + sizeX) * 4 - 1);
            int y = Math.clamp(quartY, minSectionY * 4, (minSectionY + sizeY) * 4 - 1);
            int z = Math.clamp(quartZ, minSectionZ * 4, (minSectionZ + sizeZ) * 4 - 1);
            PalettedContainer<Holder<Biome>> cells = biomes[index((x >> 2) - minSectionX, (y >> 2) - minSectionY, (z >> 2) - minSectionZ)];
            return cells == null ? unknownBiome : cells.get(x & 3, y & 3, z & 3);
        }

        private BlockState state(int x, int y, int z) {
            int section = section(x, y, z);
            PalettedContainer<BlockState> container = section < 0 ? null : states[section];
            return container == null ? AIR : container.get(x & 15, y & 15, z & 15);
        }

        /** The section holding the position, or -1 outside the area. */
        private int section(int x, int y, int z) {
            if (!contains(x, y, z)) {
                return -1;
            }
            return index((x >> 4) - minSectionX, (y >> 4) - minSectionY, (z >> 4) - minSectionZ);
        }

        @Override
        public QBlockState blockState(int x, int y, int z) {
            return BlockStateAdapter.api(state(x, y, z));
        }

        @Override
        public int blockLight(int x, int y, int z) {
            int section = section(x, y, z);
            DataLayer light = section < 0 ? null : blockLight[section];
            return light == null ? 0 : light.get(x & 15, y & 15, z & 15);
        }

        @Override
        public int skyLight(int x, int y, int z) {
            int section = section(x, y, z);
            if (section < 0) {
                return 0;
            }
            DataLayer light = skyLight[section];
            if (light == null) {
                return states[section] == null ? 0 : 15;
            }
            return light.get(x & 15, skyFromAbove[section] ? 0 : y & 15, z & 15);
        }

        @Override
        public boolean contains(int x, int y, int z) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
        }

        @Override
        public QId biome(int x, int y, int z) {
            return IdAdapter.api(biomeManager.getBiome(x, y, z).unwrapKey().orElseThrow().identifier());
        }

        @Override
        public double collisionHeight(int x, int y, int z) {
            BlockPos pos = new BlockPos(x, y, z);
            return height(state(x, y, z).getCollisionShape(this, pos));
        }

        @Override
        public double shapeHeight(int x, int y, int z) {
            BlockPos pos = new BlockPos(x, y, z);
            return height(state(x, y, z).getShape(this, pos));
        }

        private static double height(VoxelShape shape) {
            return shape.isEmpty() ? 0 : shape.max(Direction.Axis.Y);
        }

        @Override
        public boolean isFaceFull(int x, int y, int z, QDirection face) {
            return Block.isFaceFull(state(x, y, z).getCollisionShape(this, new BlockPos(x, y, z)), PosAdapter.vanilla(face));
        }

        @Override
        public boolean canSpawnOn(int x, int y, int z, QId entityType) {
            EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.get(IdAdapter.vanilla(entityType))
                    .orElseThrow(() -> new IllegalArgumentException("There's no entity type " + entityType))
                    .value();
            return state(x, y, z).isValidSpawn(this, new BlockPos(x, y, z), type);
        }

        // As a BlockGetter, for Minecraft's own rules. Block entities aren't copied: rules that look for
        // one, such as a shulker box's shape while it opens, find none and take the block as it rests.

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return state(pos.getX(), pos.getY(), pos.getZ());
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return getBlockState(pos).getFluidState();
        }

        @Override
        public int getHeight() {
            return levelHeight;
        }

        @Override
        public int getMinY() {
            return levelMinY;
        }
    }
}
