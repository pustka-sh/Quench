package sh.pustka.quench.api.event.server;

import sh.pustka.quench.api.event.Event;
import sh.pustka.quench.api.server.QServer;

/** The server is starting: before its worlds load, so nothing in them has run yet. Fires for a dedicated server and for singleplayer's. */
public interface ServerStartingEvent extends Event {
    QServer server();
}
