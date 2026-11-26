package sh.pustka.quench.api.event.server;

import sh.pustka.quench.api.event.Event;
import sh.pustka.quench.api.server.QServer;

/** The server is stopping: before players are saved and its worlds are saved and closed. Fires for a dedicated server and for singleplayer's. */
public interface ServerStoppingEvent extends Event {
    QServer server();
}
