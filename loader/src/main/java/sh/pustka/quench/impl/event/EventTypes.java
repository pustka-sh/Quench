package sh.pustka.quench.impl.event;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

import sh.pustka.quench.api.event.Cancellable;
import sh.pustka.quench.api.event.Event;
import sh.pustka.quench.api.event.client.ClientSectionChangeEvent;
import sh.pustka.quench.api.event.client.ClientTickEvent;
import sh.pustka.quench.api.event.client.ClientWorldJoinEvent;
import sh.pustka.quench.api.event.client.ClientWorldLeaveEvent;
import sh.pustka.quench.api.event.client.HudBarEvent;
import sh.pustka.quench.api.event.client.HudRenderEvent;
import sh.pustka.quench.api.event.client.ItemTooltipEvent;
import sh.pustka.quench.api.event.client.WorldOverlayEvent;
import sh.pustka.quench.api.event.entity.EntityDeathEvent;
import sh.pustka.quench.api.event.player.BlockBreakEvent;
import sh.pustka.quench.api.event.player.BlockBrokenEvent;
import sh.pustka.quench.api.event.player.BlockUseEvent;
import sh.pustka.quench.api.event.player.ItemUseEvent;
import sh.pustka.quench.api.event.player.PlayerJoinEvent;
import sh.pustka.quench.api.event.player.PlayerLeaveEvent;
import sh.pustka.quench.api.event.server.ServerStartedEvent;
import sh.pustka.quench.api.event.server.ServerStartingEvent;
import sh.pustka.quench.api.event.server.ServerStoppedEvent;
import sh.pustka.quench.api.event.server.ServerStoppingEvent;
import sh.pustka.quench.api.event.server.ServerTickEvent;
import sh.pustka.quench.api.event.server.WorldTickEvent;

/** Every event Quench fires, by its API interface's binary name, as listeners name them in a mod's index. */
public final class EventTypes {
    /**
     * One event type.
     *
     * @param api     the interface listeners take
     * @param client  whether only the client fires it; a dedicated server never binds its listeners
     * @param factory makes the objects the event is fired with
     * @param install hands the hooks the event's dispatcher, or null when nobody listens
     */
    public record EventType<E extends EventImpl>(Class<? extends Event> api, boolean client, Supplier<E> factory,
                                                  Consumer<Dispatcher<E>> install) {
        public boolean cancellable() {
            return Cancellable.class.isAssignableFrom(api);
        }
    }

    private static final Map<String, EventType<?>> TYPES = new LinkedHashMap<>();

    static {
        server(ServerStartingEvent.class, ServerHooks.Starting::new, d -> ServerHooks.starting = d);
        server(ServerStartedEvent.class, ServerHooks.Started::new, d -> ServerHooks.started = d);
        server(ServerStoppingEvent.class, ServerHooks.Stopping::new, d -> ServerHooks.stopping = d);
        server(ServerStoppedEvent.class, ServerHooks.Stopped::new, d -> ServerHooks.stopped = d);
        server(ServerTickEvent.Start.class, ServerHooks.TickStart::new, d -> ServerHooks.tickStart = d);
        server(ServerTickEvent.End.class, ServerHooks.TickEnd::new, d -> ServerHooks.tickEnd = d);
        server(WorldTickEvent.Start.class, ServerHooks.WorldTickStart::new, d -> ServerHooks.worldTickStart = d);
        server(WorldTickEvent.End.class, ServerHooks.WorldTickEnd::new, d -> ServerHooks.worldTickEnd = d);
        server(PlayerJoinEvent.class, ServerHooks.Join::new, d -> ServerHooks.join = d);
        server(PlayerLeaveEvent.class, ServerHooks.Leave::new, d -> ServerHooks.leave = d);
        server(BlockBreakEvent.class, InteractionHooks.Break::new, d -> InteractionHooks.blockBreak = d);
        server(BlockBrokenEvent.class, InteractionHooks.Broken::new, d -> InteractionHooks.blockBroken = d);
        server(BlockUseEvent.class, InteractionHooks.Use::new, d -> InteractionHooks.blockUse = d);
        server(ItemUseEvent.class, InteractionHooks.ItemUse::new, d -> InteractionHooks.itemUse = d);
        server(EntityDeathEvent.class, EntityHooks.Death::new, d -> EntityHooks.death = d);
        client(ClientTickEvent.Start.class, ClientEvents.TickStart::new, d -> ClientHooks.tickStart = d);
        client(ClientTickEvent.End.class, ClientEvents.TickEnd::new, d -> ClientHooks.tickEnd = d);
        client(ClientWorldJoinEvent.class, ClientEvents.Join::new, d -> ClientHooks.join = d);
        client(ClientWorldLeaveEvent.class, ClientEvents.Leave::new, d -> ClientHooks.leave = d);
        client(ClientSectionChangeEvent.class, ClientEvents.SectionChange::new, d -> ClientHooks.sectionChange = d);
        client(HudRenderEvent.class, ClientEvents.Hud::new, d -> ClientHooks.hud = d);
        client(HudBarEvent.Pre.class, ClientEvents.HudBar.Pre::new, d -> ClientHooks.hudBarPre = d);
        client(HudBarEvent.Post.class, ClientEvents.HudBar.Post::new, d -> ClientHooks.hudBarPost = d);
        client(WorldOverlayEvent.class, ClientEvents.Overlay::new, d -> ClientHooks.overlay = d);
        client(ItemTooltipEvent.class, ClientEvents.Tooltip::new, d -> ClientHooks.tooltip = d);
    }

    private EventTypes() {
    }

    private static <E extends EventImpl> void server(Class<? extends Event> api, Supplier<E> factory, Consumer<Dispatcher<E>> install) {
        TYPES.put(api.getName(), new EventType<>(api, false, factory, install));
    }

    private static <E extends EventImpl> void client(Class<? extends Event> api, Supplier<E> factory, Consumer<Dispatcher<E>> install) {
        TYPES.put(api.getName(), new EventType<>(api, true, factory, install));
    }

    /** The event type listeners name this way, such as {@code sh.pustka.quench.api.event.server.ServerTickEvent$End}, or null. */
    public static EventType<?> byName(String name) {
        return TYPES.get(name);
    }

    public static Iterable<EventType<?>> all() {
        return TYPES.values();
    }
}
