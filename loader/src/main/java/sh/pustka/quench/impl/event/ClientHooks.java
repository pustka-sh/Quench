package sh.pustka.quench.impl.event;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;

import sh.pustka.quench.api.client.QClient;
import sh.pustka.quench.api.world.QWorld;

/** The client's events, fired by Quench's patches in {@code Minecraft} on the client's main thread. Never loaded on a dedicated server. */
public final class ClientHooks {
    static volatile Dispatcher<ClientEvents.TickStart> tickStart;
    static volatile Dispatcher<ClientEvents.TickEnd> tickEnd;
    static volatile Dispatcher<ClientEvents.Join> join;
    static volatile Dispatcher<ClientEvents.Leave> leave;
    /** The world the client last switched to, since by the time the hook runs, {@code Minecraft.level} already holds the next one. */
    private static ClientLevel current;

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

    public static void tickEnd(Minecraft client) {
        Dispatcher<ClientEvents.TickEnd> dispatcher = tickEnd;
        if (dispatcher != null) {
            ClientEvents.TickEnd event = dispatcher.acquire();
            event.client = (QClient) (Object) client;
            dispatcher.fire(event);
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
