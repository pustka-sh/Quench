package sh.pustka.quench.api.world;

import java.util.List;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.block.QBlockState;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.impl.adapter.SnapshotAdapter;
import sh.pustka.quench.impl.adapter.WorldAdapter;

/**
 * One dimension of a world, such as the overworld, as the client or the server sees it. On the
 * server it's a {@link QServerWorld}, which can also be changed.
 *
 * <p>Use a world from its own thread: the server thread for a server's, the client's main thread
 * for the client's. Worker threads read worlds through snapshots instead.
 */
public interface QWorld {
    /** True for the client's copy of a world, which shows what the server sends it. */
    default boolean isClient() {
        return WorldAdapter.isClient(this);
    }

    /** Which dimension this is, such as {@code minecraft:overworld} or {@code minecraft:the_nether}. */
    default QId dimension() {
        return WorldAdapter.dimension(this);
    }

    /**
     * The block at a position, or void air outside the world's height. On the server, a chunk that
     * isn't loaded is loaded first, or generated, which takes a while: check {@link #isLoaded} first
     * where that matters. The client shows air in chunks it hasn't been sent.
     */
    default QBlockState blockState(QPos pos) {
        return WorldAdapter.blockState(this, pos);
    }

    /** Whether the chunk holding this position is loaded. */
    default boolean isLoaded(QPos pos) {
        return WorldAdapter.isLoaded(this, pos);
    }

    /** Light from blocks such as torches at a position, 0 to 15. */
    default int blockLight(QPos pos) {
        return WorldAdapter.blockLight(this, pos);
    }

    /** Light from the sky at a position, 0 to 15, as it would be at noon. */
    default int skyLight(QPos pos) {
        return WorldAdapter.skyLight(this, pos);
    }

    /** The biome at a position, such as {@code minecraft:plains}, as Minecraft blends them where they meet. */
    default QId biome(QPos pos) {
        return WorldAdapter.biome(this, pos);
    }

    /** How hard the world is. */
    default QDifficulty difficulty() {
        return WorldAdapter.difficulty(this);
    }

    /** Whether the world is hardcore: one life, and hard difficulty for good. */
    default boolean isHardcore() {
        return WorldAdapter.isHardcore(this);
    }

    /** The lowest y a block can be at in this dimension, such as -64 in the overworld. */
    default int minY() {
        return WorldAdapter.minY(this);
    }

    /** The highest y a block can be at in this dimension, such as 319 in the overworld. */
    default int maxY() {
        return WorldAdapter.maxY(this);
    }

    /** How many ticks this world has run, counting up even while the time of day is changed. */
    default long gameTime() {
        return WorldAdapter.gameTime(this);
    }

    /** The players in this dimension, as a live list Minecraft keeps; don't change it. */
    default List<? extends QPlayer> players() {
        return WorldAdapter.players(this);
    }

    /**
     * A copy of the blocks and light from one corner to the other, inclusive, for reading on another
     * thread, such as a worker's. Only chunks already loaded are copied; it never loads any. Take it on
     * the world's own thread.
     *
     * @throws IllegalStateException on another thread
     */
    default WorldSnapshot snapshot(QPos from, QPos to) {
        return SnapshotAdapter.take(this, from, to);
    }
}
