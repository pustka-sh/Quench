package sh.pustka.quench.impl.event;

import sh.pustka.quench.api.client.QClient;
import sh.pustka.quench.api.event.client.ClientTickEvent;
import sh.pustka.quench.api.event.client.ClientWorldJoinEvent;
import sh.pustka.quench.api.event.client.ClientWorldLeaveEvent;
import sh.pustka.quench.api.world.QWorld;

/**
 * The client's event objects. Kept apart from {@link ClientHooks}, which names client classes a
 * dedicated server doesn't have, so binding events never loads them there.
 */
final class ClientEvents {
    private ClientEvents() {
    }

    abstract static class OfClient extends EventImpl {
        QClient client;

        public QClient client() {
            return client;
        }

        @Override
        protected void clear() {
            client = null;
        }
    }

    static final class TickStart extends OfClient implements ClientTickEvent.Start {
    }

    static final class TickEnd extends OfClient implements ClientTickEvent.End {
    }

    abstract static class OfWorld extends EventImpl {
        QWorld world;

        public QWorld world() {
            return world;
        }

        @Override
        protected void clear() {
            world = null;
        }
    }

    static final class Join extends OfWorld implements ClientWorldJoinEvent {
    }

    static final class Leave extends OfWorld implements ClientWorldLeaveEvent {
    }
}
