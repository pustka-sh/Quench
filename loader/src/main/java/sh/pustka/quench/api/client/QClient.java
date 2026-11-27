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

    /** Whether a Shift key is held, such as for a tooltip's details. */
    default boolean isShiftDown() {
        return ClientAdapter.isShiftDown(this);
    }

    /** Whether a Control key is held, or Command on a Mac, as Minecraft's own shortcuts take it. */
    default boolean isControlDown() {
        return ClientAdapter.isControlDown(this);
    }

    /**
     * The HUD's own tick count, which its animations go by, such as the hearts' shaking when health
     * is low: for drawing in step with them.
     */
    default int hudTicks() {
        return ClientAdapter.hudTicks(this);
    }

    /**
     * How wide the text is in the GUI's pixels, as the HUD and tooltips write it: for sizing a
     * tooltip image with text in it, before anything draws.
     */
    default int textWidth(String text) {
        return ClientAdapter.textWidth(this, text);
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
