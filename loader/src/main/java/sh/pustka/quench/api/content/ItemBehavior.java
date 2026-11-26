package sh.pustka.quench.api.content;

import sh.pustka.quench.api.entity.QHand;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.item.QItemStack;
import sh.pustka.quench.api.world.QDirection;
import sh.pustka.quench.api.world.QPos;
import sh.pustka.quench.api.world.QWorld;

/**
 * What a mod's own item does when it's used. Name the class under the item's {@code "behavior"}; it
 * needs a public constructor that takes no arguments. Both methods run on the client too, to show
 * the result at once, so change the world only on the server.
 */
public interface ItemBehavior {
    /** A player right-clicks with it, aiming at nothing. */
    default UseResult use(QPlayer player, QWorld world, QItemStack stack, QHand hand) {
        return UseResult.PASS;
    }

    /** A player right-clicks a block with it, once the block itself has had its turn and passed. */
    default UseResult useOn(QPlayer player, QWorld world, QItemStack stack, QHand hand, QPos pos, QDirection face) {
        return UseResult.PASS;
    }
}
