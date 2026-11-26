package sh.pustka.quench.api.event.player;

import sh.pustka.quench.api.entity.QHand;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.event.Cancellable;
import sh.pustka.quench.api.item.QItemStack;
import sh.pustka.quench.api.world.QServerWorld;

/**
 * A player uses the item in a hand without aiming at a block, on the server: eating, drinking,
 * throwing, drawing a bow. Cancelling stops it.
 */
public interface ItemUseEvent extends Cancellable {
    QPlayer player();

    QServerWorld world();

    QItemStack stack();

    QHand hand();
}
