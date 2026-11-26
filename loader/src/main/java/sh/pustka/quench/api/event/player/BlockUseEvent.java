package sh.pustka.quench.api.event.player;

import sh.pustka.quench.api.block.QBlockState;
import sh.pustka.quench.api.entity.QHand;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.event.Cancellable;
import sh.pustka.quench.api.item.QItemStack;
import sh.pustka.quench.api.world.QPos;
import sh.pustka.quench.api.world.QServerWorld;

/**
 * A player right-clicks a block, on the server, before the block or the item in hand does anything:
 * opening a chest, flipping a lever, placing a block. It fires once per hand that tries. Cancelling
 * stops the block and the item, and the hand doesn't swing.
 */
public interface BlockUseEvent extends Cancellable {
    QPlayer player();

    QServerWorld world();

    QPos pos();

    QBlockState state();

    /** What's in the hand, possibly empty. */
    QItemStack stack();

    QHand hand();
}
