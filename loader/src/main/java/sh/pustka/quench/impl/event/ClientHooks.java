package sh.pustka.quench.impl.event;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

import sh.pustka.quench.api.client.QClient;
import sh.pustka.quench.api.event.client.HudBarEvent;
import sh.pustka.quench.api.item.QItemStack;
import sh.pustka.quench.api.world.QWorld;
import sh.pustka.quench.impl.client.HudCanvasImpl;
import sh.pustka.quench.impl.client.TooltipImages;
import sh.pustka.quench.impl.client.WorldOverlayImpl;

/** The client's events, fired by Quench's patches in {@code Minecraft} on the client's main thread. Never loaded on a dedicated server. */
public final class ClientHooks {
    static volatile Dispatcher<ClientEvents.TickStart> tickStart;
    static volatile Dispatcher<ClientEvents.TickEnd> tickEnd;
    static volatile Dispatcher<ClientEvents.Join> join;
    static volatile Dispatcher<ClientEvents.Leave> leave;
    static volatile Dispatcher<ClientEvents.Hud> hud;
    static volatile Dispatcher<ClientEvents.Overlay> overlay;
    static volatile Dispatcher<ClientEvents.Tooltip> tooltip;
    static volatile Dispatcher<ClientEvents.HudBar.Pre> hudBarPre;
    static volatile Dispatcher<ClientEvents.HudBar.Post> hudBarPost;
    static volatile Dispatcher<ClientEvents.SectionChange> sectionChange;
    /** A status bar is 10 icons, 9 pixels wide and 8 apart. */
    private static final int BAR_WIDTH = 81;
    private static final int ONE_ROW = 10;
    /** The world the client last switched to, since by the time the hook runs, {@code Minecraft.level} already holds the next one. */
    private static ClientLevel current;
    private static final HudCanvasImpl CANVAS = new HudCanvasImpl();
    private static final HudCanvasImpl BAR_CANVAS = new HudCanvasImpl();

    private ClientHooks() {
    }

    public static void tickStart(Minecraft client) {
        Dispatcher<ClientEvents.TickStart> dispatcher = tickStart;
        if (dispatcher != null) {
            ClientEvents.TickStart event = dispatcher.acquire();
            event.client = (QClient) (Object) client;
            dispatcher.fire(event);
        }
    }

    /**
     * At the end of {@code Minecraft.tick}, which runs inside the gizmo collection of the tick: the
     * world overlay event fires here too, so what it draws is collected with the tick's gizmos.
     */
    public static void tickEnd(Minecraft client) {
        Dispatcher<ClientEvents.TickEnd> dispatcher = tickEnd;
        if (dispatcher != null) {
            ClientEvents.TickEnd event = dispatcher.acquire();
            event.client = (QClient) (Object) client;
            dispatcher.fire(event);
        }
        Dispatcher<ClientEvents.Overlay> drawing = overlay;
        if (drawing != null && client.level != null) {
            ClientEvents.Overlay event = drawing.acquire();
            event.world = (QWorld) (Object) client.level;
            event.overlay = WorldOverlayImpl.INSTANCE;
            drawing.fire(event);
        }
    }

    /** At the end of {@code Hud.extractRenderState}: not while the HUD is hidden or a world is loading, as vanilla's own HUD. */
    public static void hud(boolean hidden, GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        Dispatcher<ClientEvents.Hud> dispatcher = hud;
        Minecraft client = Minecraft.getInstance();
        if (dispatcher == null || hidden || client.gui.screen() instanceof LevelLoadingScreen) {
            return;
        }
        CANVAS.use(graphics);
        try {
            ClientEvents.Hud event = dispatcher.acquire();
            event.client = (QClient) (Object) client;
            event.canvas = CANVAS;
            event.partialTick = deltaTracker.getGameTimeDeltaPartialTick(false);
            dispatcher.fire(event);
        } finally {
            CANVAS.use(null);
        }
    }

    /**
     * At the start of {@code Hud.extractHearts}, with where it draws them. True when a listener
     * cancelled, and the patch then returns at once, leaving the hearts out; Post has fired by then.
     */
    public static boolean healthBarStart(GuiGraphicsExtractor graphics, int left, int top, int rowHeight) {
        return barStart(HudBarEvent.Bar.HEALTH, graphics, left, left + BAR_WIDTH, top, rowHeight);
    }

    /** Before each of {@code Hud.extractHearts}'s returns. */
    public static void healthBarEnd(GuiGraphicsExtractor graphics, int left, int top, int rowHeight) {
        barEnd(HudBarEvent.Bar.HEALTH, graphics, left, left + BAR_WIDTH, top, rowHeight);
    }

    /** At the start of {@code Hud.extractFood}, which draws from the bar's right edge; as {@link #healthBarStart}. */
    public static boolean foodBarStart(GuiGraphicsExtractor graphics, int right, int top) {
        return barStart(HudBarEvent.Bar.FOOD, graphics, right - BAR_WIDTH, right, top, ONE_ROW);
    }

    /** Before each of {@code Hud.extractFood}'s returns. */
    public static void foodBarEnd(GuiGraphicsExtractor graphics, int right, int top) {
        barEnd(HudBarEvent.Bar.FOOD, graphics, right - BAR_WIDTH, right, top, ONE_ROW);
    }

    private static boolean barStart(HudBarEvent.Bar bar, GuiGraphicsExtractor graphics, int left, int right, int top, int rowHeight) {
        Dispatcher<ClientEvents.HudBar.Pre> dispatcher = hudBarPre;
        if (dispatcher == null) {
            return false;
        }
        boolean cancelled;
        BAR_CANVAS.use(graphics);
        try {
            ClientEvents.HudBar.Pre event = dispatcher.acquire();
            place(event.at, bar, left, right, top, rowHeight);
            cancelled = dispatcher.fire(event);
        } finally {
            BAR_CANVAS.use(null);
        }
        if (cancelled) {
            barEnd(bar, graphics, left, right, top, rowHeight);
        }
        return cancelled;
    }

    private static void barEnd(HudBarEvent.Bar bar, GuiGraphicsExtractor graphics, int left, int right, int top, int rowHeight) {
        Dispatcher<ClientEvents.HudBar.Post> dispatcher = hudBarPost;
        if (dispatcher == null) {
            return;
        }
        BAR_CANVAS.use(graphics);
        try {
            ClientEvents.HudBar.Post event = dispatcher.acquire();
            place(event.at, bar, left, right, top, rowHeight);
            dispatcher.fire(event);
        } finally {
            BAR_CANVAS.use(null);
        }
    }

    private static void place(ClientEvents.BarPlace at, HudBarEvent.Bar bar, int left, int right, int top, int rowHeight) {
        at.client = (QClient) (Object) Minecraft.getInstance();
        at.canvas = BAR_CANVAS;
        at.bar = bar;
        at.left = left;
        at.right = right;
        at.top = top;
        at.rowHeight = rowHeight;
    }

    /**
     * Before {@code ItemStack.getTooltipLines} returns its lines: listeners' lines and images go at
     * the end. An empty list Minecraft returns can't be added to, so lines are always copied. An
     * item that hides its tooltip gets none, as Minecraft hides it outside creative mode.
     */
    public static List<Component> tooltip(List<Component> lines, ItemStack stack, TooltipFlag flag) {
        Dispatcher<ClientEvents.Tooltip> dispatcher = tooltip;
        if (dispatcher == null || !flag.isCreative() && stack.getOrDefault(DataComponents.TOOLTIP_DISPLAY, TooltipDisplay.DEFAULT).hideTooltip()) {
            return lines;
        }
        ClientEvents.Tooltip event = dispatcher.acquire();
        event.stack = (QItemStack) (Object) stack;
        event.advanced = flag.isAdvanced();
        // The event keeps the lines it gathered through fire, which clears the rest of it
        try {
            dispatcher.fire(event);
            if (event.added.isEmpty()) {
                return lines;
            }
            List<Component> result = new ArrayList<>(lines);
            for (Object added : event.added) {
                if (added instanceof ClientEvents.Line line) {
                    result.add(Component.literal(line.text()).withColor(line.color()));
                } else if (added instanceof ClientEvents.Image image) {
                    result.add(TooltipImages.line(image.width(), image.height(), image.image()));
                }
            }
            return result;
        } finally {
            event.added.clear();
        }
    }

    /**
     * At the start of {@code LevelExtractor.setSectionDirty}, which every block change, light update and
     * chunk arriving goes through to have the section drawn again.
     */
    public static void sectionChanged(int sectionX, int sectionY, int sectionZ) {
        Dispatcher<ClientEvents.SectionChange> dispatcher = sectionChange;
        ClientLevel level;
        if (dispatcher == null || (level = Minecraft.getInstance().level) == null) {
            return;
        }
        ClientEvents.SectionChange event = dispatcher.acquire();
        event.world = (QWorld) (Object) level;
        event.sectionX = sectionX;
        event.sectionY = sectionY;
        event.sectionZ = sectionZ;
        dispatcher.fire(event);
    }

    /**
     * At the start of {@code Minecraft.updateLevelInEngines}, which every change of world goes
     * through: joining, leaving, and moving between dimensions. Null means no world.
     */
    public static void levelChanging(ClientLevel next) {
        ClientLevel previous = current;
        if (previous == next) {
            return;
        }
        current = next;
        Dispatcher<ClientEvents.Leave> leaving = leave;
        if (previous != null && leaving != null) {
            ClientEvents.Leave event = leaving.acquire();
            event.world = (QWorld) (Object) previous;
            leaving.fire(event);
        }
        Dispatcher<ClientEvents.Join> joining = join;
        if (next != null && joining != null) {
            ClientEvents.Join event = joining.acquire();
            event.world = (QWorld) (Object) next;
            joining.fire(event);
        }
    }
}
