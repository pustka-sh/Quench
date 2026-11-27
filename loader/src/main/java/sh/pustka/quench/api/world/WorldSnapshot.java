package sh.pustka.quench.api.world;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.block.QBlockState;

/**
 * A copy of part of a world, from {@link QWorld#snapshot}, that any thread can read, such as a
 * worker's: blocks and light as they were when it was taken. Copying is cheap, since Minecraft keeps
 * each 16-block section's blocks packed, so take a fresh one for each piece of work.
 */
public interface WorldSnapshot {
    /** The block there, or air outside the area or in chunks that weren't loaded. */
    QBlockState blockState(int x, int y, int z);

    default QBlockState blockState(QPos pos) {
        return blockState(pos.x(), pos.y(), pos.z());
    }

    /** Light from blocks there, 0 to 15. */
    int blockLight(int x, int y, int z);

    /** Light from the sky there, 0 to 15, as it would be at noon. */
    int skyLight(int x, int y, int z);

    /** Whether the position is in the area copied: in loaded chunks, from one corner to the other. */
    boolean contains(int x, int y, int z);

    /**
     * The biome there, such as {@code minecraft:plains}, as Minecraft blends them where they meet.
     * Blending looks a few blocks around, so right at the area's edge it uses the nearest biomes inside.
     */
    QId biome(int x, int y, int z);

    /**
     * How high the block there stops things passing through it, from its bottom: 1 for a full block,
     * 0.5 for a bottom slab, 1.5 for a fence, and 0 for air, flowers and others nothing bumps into.
     */
    double collisionHeight(int x, int y, int z);

    /** How high the block there reaches as Minecraft outlines it: 1 for a full block, 0.125 for a thin layer of snow, 0 for air. */
    double shapeHeight(int x, int y, int z);

    /**
     * Whether a mob of the type could stand on the block there to spawn, by the block alone: light,
     * the space above, and the mob's own rules aren't counted. Glass, leaves and bottom slabs aren't
     * for most mobs, for instance, and magma blocks are only for mobs that don't burn.
     *
     * @param entityType such as {@code minecraft:zombie}
     * @throws IllegalArgumentException for an entity type there isn't
     */
    boolean canSpawnOn(int x, int y, int z, QId entityType);

    /**
     * Whether the block there stops things passing through all of one face of its cube: every face
     * of a full block, the bottom of a bottom slab or a carpet, and none of a fence's.
     */
    boolean isFaceFull(int x, int y, int z, QDirection face);
}
