package sh.pustka.quench.api.content;

import sh.pustka.quench.api.block.QBlockState;
import sh.pustka.quench.api.entity.QEntity;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.world.QPos;
import sh.pustka.quench.api.world.QServerWorld;
import sh.pustka.quench.api.world.QWorld;

/**
 * What a mod's own block does, beyond what its content file sets. Name the class under the block's
 * {@code "behavior"}; it needs a public constructor that takes no arguments, and Quench makes one per
 * block. Override only what the block does; each method does nothing by default.
 *
 * <pre>{@code
 * public final class RubyLamp implements BlockBehavior {
 *     public UseResult use(QPlayer player, QWorld world, QPos pos, QBlockState state) {
 *         if (world instanceof QServerWorld server) {
 *             server.setBlockState(pos, state.cycle(LIT));
 *         }
 *         return UseResult.SUCCESS;
 *     }
 * }
 * }</pre>
 */
public interface BlockBehavior {
    /**
     * A player right-clicks the block, before the item in their hand gets a turn: {@link UseResult#PASS}
     * lets the item act, as placing a block would. A sneaking player holding something skips this.
     * It runs on the client too, to show the result at once, so change the world only on the server.
     */
    default UseResult use(QPlayer player, QWorld world, QPos pos, QBlockState state) {
        return UseResult.PASS;
    }

    /** The block was just put here, by anything: a player, a piston, a command. On the server. */
    default void placed(QServerWorld world, QPos pos, QBlockState state, QBlockState previous) {
    }

    /** A neighboring block changed, such as redstone next to it turning on. On the server. */
    default void neighborChanged(QServerWorld world, QPos pos, QBlockState state) {
    }

    /** A random tick, as crops grow by. Only for blocks whose content file sets {@code "randomTicks": true}. On the server. */
    default void randomTick(QServerWorld world, QPos pos, QBlockState state) {
    }

    /** An entity walks on the block, on both the client and the server. */
    default void steppedOn(QWorld world, QPos pos, QBlockState state, QEntity entity) {
    }
}
