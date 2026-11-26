package sh.pustka.quench.api.event.client;

import sh.pustka.quench.api.client.QClient;
import sh.pustka.quench.api.event.Event;

/**
 * A client tick, 20 a second, in menus too: listen to {@link Start} or {@link End}. It runs on the
 * client's main thread, separate from singleplayer's server ticks.
 */
public interface ClientTickEvent extends Event {
    QClient client();

    /** Before the client's tick: input, the world and the screen haven't moved on yet. */
    interface Start extends ClientTickEvent {
    }

    /**
     * After the client's tick. Within it, world overlays can be drawn: see the rendering hooks.
     */
    interface End extends ClientTickEvent {
    }
}
