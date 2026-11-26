package sh.pustka.quench.api.event.player;

import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.event.Event;

/** A player has joined the server and is in its world, after Minecraft's own welcome. Also for singleplayer's own player. */
public interface PlayerJoinEvent extends Event {
    QPlayer player();
}
