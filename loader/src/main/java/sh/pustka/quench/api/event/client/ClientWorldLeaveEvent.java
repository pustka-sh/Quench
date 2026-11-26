package sh.pustka.quench.api.event.client;

import sh.pustka.quench.api.event.Event;
import sh.pustka.quench.api.world.QWorld;

/** The client is done with a world: leaving it, or moving to another dimension. A good time to drop what you kept about it. */
public interface ClientWorldLeaveEvent extends Event {
    QWorld world();
}
