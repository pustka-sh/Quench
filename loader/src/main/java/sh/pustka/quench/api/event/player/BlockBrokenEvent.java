package sh.pustka.quench.api.event.player;

import sh.pustka.quench.api.block.QBlockState;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.event.Event;
import sh.pustka.quench.api.world.QPos;
import sh.pustka.quench.api.world.QServerWorld;

/**
 * A player has broken a block, on the server: it's gone from the world, and its drops and the
 * tool's wear come next. Breaking more blocks from here, as a tree feller does, is fine.
 */
public interface BlockBrokenEvent extends Event {
    QPlayer player();

    QServerWorld world();

    QPos pos();

    /** The block as it was before it broke. */
    QBlockState state();
}
