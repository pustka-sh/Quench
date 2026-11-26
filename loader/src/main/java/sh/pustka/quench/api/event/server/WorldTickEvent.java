package sh.pustka.quench.api.event.server;

import sh.pustka.quench.api.event.Event;
import sh.pustka.quench.api.world.QServerWorld;

/** One dimension's tick on the server, inside the server's: listen to {@link Start} or {@link End}. */
public interface WorldTickEvent extends Event {
    QServerWorld world();

    /** Before the dimension's blocks, entities and weather tick. */
    interface Start extends WorldTickEvent {
    }

    /** After everything in the dimension has ticked. */
    interface End extends WorldTickEvent {
    }
}
