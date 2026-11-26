package sh.pustka.quench.api.world;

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
}
