package sh.pustka.quench.api.world;

import sh.pustka.quench.api.block.QBlockState;
import sh.pustka.quench.api.server.QServer;
import sh.pustka.quench.impl.adapter.WorldAdapter;

/** A dimension on the server, the copy that's saved and that players' clients are sent. */
public interface QServerWorld extends QWorld {
    default QServer server() {
        return WorldAdapter.server(this);
    }

    /**
     * Puts a block here, updating neighbors and telling clients, as placing it would. Nothing drops
     * from the block it replaces.
     *
     * @return false if nothing changed, such as outside the world's height
     */
    default boolean setBlockState(QPos pos, QBlockState state) {
        return WorldAdapter.setBlockState(this, pos, state);
    }

    /**
     * Breaks the block here with its sound and particles, as an explosion or a piston would, and
     * leaves air. To break it as a player would, with their tool, use {@code QPlayer.breakBlock}.
     *
     * @param drops whether the block drops what it would with no tool
     * @return false if there was nothing to break
     */
    default boolean breakBlock(QPos pos, boolean drops) {
        return WorldAdapter.breakBlock(this, pos, drops);
    }
}
