package sh.pustka.quench.api.event.server;

import sh.pustka.quench.api.event.Event;
import sh.pustka.quench.api.server.QServer;

/**
 * A server tick, 20 a second while it keeps up: listen to {@link Start} or {@link End}. A paused
 * singleplayer game, or a dedicated server paused while empty, doesn't tick.
 */
public interface ServerTickEvent extends Event {
    QServer server();

    /** Before anything in the tick: worlds, players and commands are as the last tick left them. */
    interface Start extends ServerTickEvent {
    }

    /** After everything in the tick, worlds included. */
    interface End extends ServerTickEvent {
    }
}
