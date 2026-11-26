package sh.pustka.quench.api.client;

import java.util.Optional;

import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.world.QWorld;
import sh.pustka.quench.impl.adapter.ClientAdapter;

/** The game client: the window, and the world the player is in, if any. Use it from the client's main thread. */
public interface QClient {
    /** The world the player is in, as the client sees it; empty on the title screen and in menus outside a world. */
    default Optional<QWorld> world() {
        return Optional.ofNullable(ClientAdapter.world(this));
    }

    /** The player using this client, while they're in a world. */
    default Optional<QPlayer> player() {
        return Optional.ofNullable(ClientAdapter.player(this));
    }

    /**
     * The client.
     *
     * @throws IllegalStateException on a dedicated server, which has none
     */
    static QClient get() {
        return ClientAdapter.client();
    }
}
