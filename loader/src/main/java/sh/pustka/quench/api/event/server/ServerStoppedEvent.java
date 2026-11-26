package sh.pustka.quench.api.event.server;

import sh.pustka.quench.api.event.Event;
import sh.pustka.quench.api.server.QServer;

/** The server has stopped: its worlds are saved and closed. On the client, singleplayer can start another. Fires for a dedicated server and for singleplayer's. */
public interface ServerStoppedEvent extends Event {
    QServer server();
}
