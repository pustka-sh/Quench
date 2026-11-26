package sh.pustka.quench.impl.event;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import sh.pustka.quench.api.client.QClient;
import sh.pustka.quench.api.item.QItemStack;
import sh.pustka.quench.api.world.QWorld;
import sh.pustka.quench.impl.client.HudCanvasImpl;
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
    /** The world the client last switched to, since by the time the hook runs, {@code Minecraft.level} already holds the next one. */
    private static ClientLevel current;
    private static final HudCanvasImpl CANVAS = new HudCanvasImpl();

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
     * Before {@code ItemStack.getTooltipLines} returns its lines: listeners' lines go at the end. An
     * empty list Minecraft returns can't be added to, so that one is copied first.
     */
    public static List<Component> tooltip(List<Component> lines, ItemStack stack, TooltipFlag flag) {
        Dispatcher<ClientEvents.Tooltip> dispatcher = tooltip;
        if (dispatcher == null) {
            return lines;
        }
        ClientEvents.Tooltip event = dispatcher.acquire();
        event.stack = (QItemStack) (Object) stack;
        event.advanced = flag.isAdvanced();
        // The event keeps the lines it gathered through fire, which clears the rest of it
        try {
            dispatcher.fire(event);
            if (event.lines.isEmpty()) {
                return lines;
            }
            List<Component> result = new ArrayList<>(lines);
            for (int i = 0; i < event.lines.size(); i++) {
                result.add(Component.literal(event.lines.get(i)).withColor(event.colors.get(i)));
            }
            return result;
        } finally {
            event.lines.clear();
            event.colors.clear();
        }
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
