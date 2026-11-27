package sh.pustka.quench.impl.event;

import java.util.ArrayList;
import java.util.List;

import sh.pustka.quench.api.client.HudCanvas;
import sh.pustka.quench.api.client.QClient;
import sh.pustka.quench.api.client.TooltipImage;
import sh.pustka.quench.api.client.WorldOverlay;
import sh.pustka.quench.api.event.client.ClientSectionChangeEvent;
import sh.pustka.quench.api.event.client.ClientTickEvent;
import sh.pustka.quench.api.event.client.ClientWorldJoinEvent;
import sh.pustka.quench.api.event.client.ClientWorldLeaveEvent;
import sh.pustka.quench.api.event.client.HudBarEvent;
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

    static final class SectionChange extends OfWorld implements ClientSectionChangeEvent {
        int sectionX;
        int sectionY;
        int sectionZ;

        @Override
        public int sectionX() {
            return sectionX;
        }

        @Override
        public int sectionY() {
            return sectionY;
        }

        @Override
        public int sectionZ() {
            return sectionZ;
        }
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

    /** Where a status bar is; {@link HudBar.Pre} and {@link HudBar.Post} each keep one. */
    static final class BarPlace {
        QClient client;
        HudCanvas canvas;
        HudBarEvent.Bar bar;
        int left;
        int right;
        int top;
        int rowHeight;

        void clear() {
            client = null;
            canvas = null;
            bar = null;
        }
    }

    static final class HudBar {
        private HudBar() {
        }

        static final class Pre extends EventImpl.CancellableImpl implements HudBarEvent.Pre {
            final BarPlace at = new BarPlace();

            @Override
            public QClient client() {
                return at.client;
            }

            @Override
            public HudCanvas canvas() {
                return at.canvas;
            }

            @Override
            public HudBarEvent.Bar bar() {
                return at.bar;
            }

            @Override
            public int left() {
                return at.left;
            }

            @Override
            public int right() {
                return at.right;
            }

            @Override
            public int top() {
                return at.top;
            }

            @Override
            public int rowHeight() {
                return at.rowHeight;
            }

            @Override
            protected void clear() {
                at.clear();
            }
        }

        static final class Post extends EventImpl implements HudBarEvent.Post {
            final BarPlace at = new BarPlace();

            @Override
            public QClient client() {
                return at.client;
            }

            @Override
            public HudCanvas canvas() {
                return at.canvas;
            }

            @Override
            public HudBarEvent.Bar bar() {
                return at.bar;
            }

            @Override
            public int left() {
                return at.left;
            }

            @Override
            public int right() {
                return at.right;
            }

            @Override
            public int top() {
                return at.top;
            }

            @Override
            public int rowHeight() {
                return at.rowHeight;
            }

            @Override
            protected void clear() {
                at.clear();
            }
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

    /** A line of text a listener added to a tooltip. */
    record Line(String text, int color) {
    }

    /** An image a listener added to a tooltip. */
    record Image(int width, int height, TooltipImage image) {
    }

    /**
     * Lines and images listeners add are kept here, as {@link Line}s and {@link Image}s in the order
     * they came, then added to Minecraft's own lines as it returns them: the hook reads and empties
     * them after firing, so {@link #clear()} leaves them. Only the hook, which is client code, makes
     * Minecraft's lines of them.
     */
    static final class Tooltip extends EventImpl implements ItemTooltipEvent {
        QItemStack stack;
        boolean advanced;
        final List<Object> added = new ArrayList<>();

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
            added.add(new Line(line, color));
        }

        @Override
        public void addImage(int width, int height, TooltipImage image) {
            if (width < 0 || height < 0) {
                throw new IllegalArgumentException("A tooltip image can't be " + width + " by " + height);
            }
            added.add(new Image(width, height, java.util.Objects.requireNonNull(image, "image")));
        }

        @Override
        protected void clear() {
            stack = null;
        }
    }
}
