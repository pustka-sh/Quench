package sh.pustka.quench.api.event.client;

import sh.pustka.quench.api.event.Event;
import sh.pustka.quench.api.world.QWorld;

/**
 * The client has a new world: joining a server or singleplayer, or moving to another dimension,
 * which is a {@link ClientWorldLeaveEvent} for the old one first.
 */
public interface ClientWorldJoinEvent extends Event {
    QWorld world();
}
