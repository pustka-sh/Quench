package sh.pustka.quench.api.event.player;

import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.event.Event;

/** A player is leaving the server: still in the world, just before they're saved and removed. */
public interface PlayerLeaveEvent extends Event {
    QPlayer player();
}
