package sh.pustka.quench.api.event.server;

import sh.pustka.quench.api.event.Event;
import sh.pustka.quench.api.server.QServer;

/** The server has started: its worlds are loaded, and its first tick is next. Fires for a dedicated server and for singleplayer's. */
public interface ServerStartedEvent extends Event {
    QServer server();
}
