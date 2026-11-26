package sh.pustka.quench.impl.event;

import java.util.ArrayList;
import java.util.List;

import sh.pustka.quench.api.client.HudCanvas;
import sh.pustka.quench.api.client.QClient;
import sh.pustka.quench.api.client.WorldOverlay;
import sh.pustka.quench.api.event.client.ClientTickEvent;
import sh.pustka.quench.api.event.client.ClientWorldJoinEvent;
import sh.pustka.quench.api.event.client.ClientWorldLeaveEvent;
import sh.pustka.quench.api.event.client.HudRenderEvent;
import sh.pustka.quench.api.event.client.ItemTooltipEvent;
import sh.pustka.quench.api.event.client.WorldOverlayEvent;
import sh.pustka.quench.api.item.QItemStack;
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

    static final class Hud extends EventImpl implements HudRenderEvent {
        QClient client;
        HudCanvas canvas;
        float partialTick;

        @Override
        public QClient client() {
            return client;
        }

        @Override
        public HudCanvas canvas() {
            return canvas;
        }

        @Override
        public float partialTick() {
            return partialTick;
        }

        @Override
        protected void clear() {
            client = null;
            canvas = null;
        }
    }

    static final class Overlay extends OfWorld implements WorldOverlayEvent {
        WorldOverlay overlay;

        @Override
        public WorldOverlay overlay() {
            return overlay;
        }

        @Override
        protected void clear() {
            super.clear();
            overlay = null;
        }
    }

    /**
     * Lines listeners add are kept here, then added to Minecraft's own as it returns them: the hook
     * reads and empties them after firing, so {@link #clear()} leaves them.
     */
    static final class Tooltip extends EventImpl implements ItemTooltipEvent {
        QItemStack stack;
        boolean advanced;
        final List<String> lines = new ArrayList<>();
        final List<Integer> colors = new ArrayList<>();

        @Override
        public QItemStack stack() {
            return stack;
        }

        @Override
        public boolean advanced() {
            return advanced;
        }

        @Override
        public void add(String line) {
            add(line, 0xAAAAAA);
        }

        @Override
        public void add(String line, int color) {
            lines.add(line);
            colors.add(color);
        }

        @Override
        protected void clear() {
            stack = null;
        }
    }
}
