package sh.pustka.quench.api.event.client;

import sh.pustka.quench.api.client.WorldOverlay;
import sh.pustka.quench.api.event.Event;
import sh.pustka.quench.api.world.QWorld;

/**
 * Each client tick in a world, right after {@link ClientTickEvent.End}: draw in the world with
 * {@link #overlay()}. What's drawn shows until the next tick's overlay replaces it.
 */
public interface WorldOverlayEvent extends Event {
    QWorld world();

    WorldOverlay overlay();
}
