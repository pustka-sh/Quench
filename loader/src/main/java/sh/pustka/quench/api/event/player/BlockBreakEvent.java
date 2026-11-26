package sh.pustka.quench.api.event.player;

import sh.pustka.quench.api.block.QBlockState;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.event.Cancellable;
import sh.pustka.quench.api.world.QPos;
import sh.pustka.quench.api.world.QServerWorld;

/**
 * A player is about to break a block, on the server. Minecraft has already checked that they may:
 * their game mode, the tool, protected spawn. Cancelling keeps the block, and the player's client
 * is told it's still there.
 */
public interface BlockBreakEvent extends Cancellable {
    QPlayer player();

    QServerWorld world();

    QPos pos();

    /** The block, still in place. */
    QBlockState state();
}
