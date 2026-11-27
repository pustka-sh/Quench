package sh.pustka.quench.impl.event;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.event.player.PlayerJoinEvent;
import sh.pustka.quench.api.event.player.PlayerLeaveEvent;
import sh.pustka.quench.api.event.server.ServerStartedEvent;
import sh.pustka.quench.api.event.server.ServerStartingEvent;
import sh.pustka.quench.api.event.server.ServerStoppedEvent;
import sh.pustka.quench.api.event.server.ServerStoppingEvent;
import sh.pustka.quench.api.event.server.ServerTickEvent;
import sh.pustka.quench.api.event.server.WorldTickEvent;
import sh.pustka.quench.api.server.QServer;
import sh.pustka.quench.api.world.QServerWorld;

/**
 * The server's events, which Quench's patches fire from {@code MinecraftServer}, {@code ServerLevel}
 * and {@code PlayerList}, on the server thread. Each dispatcher is null while nobody listens.
 */
public final class ServerHooks {
    static volatile Dispatcher<Starting> starting;
    static volatile Dispatcher<Started> started;
    static volatile Dispatcher<Stopping> stopping;
    static volatile Dispatcher<Stopped> stopped;
    static volatile Dispatcher<TickStart> tickStart;
    static volatile Dispatcher<TickEnd> tickEnd;
    static volatile Dispatcher<WorldTickStart> worldTickStart;
    static volatile Dispatcher<WorldTickEnd> worldTickEnd;
    static volatile Dispatcher<Join> join;
    static volatile Dispatcher<Leave> leave;
    /** The server running now, for {@code Quench.server()}: set as it starts loading worlds, cleared once it's stopped. */
    private static volatile MinecraftServer running;

    private ServerHooks() {
    }

    /** The running server, or null: before one starts, after it stops, and on the client between worlds. */
    public static MinecraftServer running() {
        return running;
    }

    /** At the start of {@code MinecraftServer.loadLevel}, before the worlds load. */
    public static void starting(MinecraftServer server) {
        running = server;
        fire(starting, server);
    }

    /** In {@code MinecraftServer.runServer}, once {@code initServer} has succeeded: the worlds are loaded and the first tick is next. */
    public static void started(MinecraftServer server) {
        fire(started, server);
    }

    /** At the start of {@code MinecraftServer.stopServer}; a tick profiler session still running reports what it has. */
    public static void stopping(MinecraftServer server) {
        fire(stopping, server);
        sh.pustka.quench.impl.profile.Profiler.serverStopping(server);
    }

    /** At the end of {@code MinecraftServer.stopServer}, once the worlds are saved and closed. */
    public static void stopped(MinecraftServer server) {
        fire(stopped, server);
        if (running == server) {
            running = null;
        }
    }

    public static void tickStart(MinecraftServer server) {
        fire(tickStart, server);
    }

    public static void tickEnd(MinecraftServer server) {
        fire(tickEnd, server);
    }

    public static void worldTickStart(ServerLevel world) {
        fireWorld(worldTickStart, world);
    }

    public static void worldTickEnd(ServerLevel world) {
        fireWorld(worldTickEnd, world);
    }

    /** At the end of {@code PlayerList.placeNewPlayer}, once the player is in the world. */
    public static void join(ServerPlayer player) {
        firePlayer(join, player);
    }

    /** At the start of {@code PlayerList.remove}. */
    public static void leave(ServerPlayer player) {
        firePlayer(leave, player);
    }

    private static <E extends OfServer> void fire(Dispatcher<E> dispatcher, MinecraftServer server) {
        if (dispatcher != null) {
            E event = dispatcher.acquire();
            event.server = (QServer) (Object) server;
            dispatcher.fire(event);
        }
    }

    private static <E extends OfWorld> void fireWorld(Dispatcher<E> dispatcher, ServerLevel world) {
        if (dispatcher != null) {
            E event = dispatcher.acquire();
            event.world = (QServerWorld) (Object) world;
            dispatcher.fire(event);
        }
    }

    private static <E extends OfPlayer> void firePlayer(Dispatcher<E> dispatcher, ServerPlayer player) {
        if (dispatcher != null) {
            E event = dispatcher.acquire();
            event.player = (QPlayer) (Object) player;
            dispatcher.fire(event);
        }
    }

    abstract static class OfServer extends EventImpl {
        QServer server;

        public QServer server() {
            return server;
        }

        @Override
        protected void clear() {
            server = null;
        }
    }

    static final class Starting extends OfServer implements ServerStartingEvent {
    }

    static final class Started extends OfServer implements ServerStartedEvent {
    }

    static final class Stopping extends OfServer implements ServerStoppingEvent {
    }

    static final class Stopped extends OfServer implements ServerStoppedEvent {
    }

    static final class TickStart extends OfServer implements ServerTickEvent.Start {
    }

    static final class TickEnd extends OfServer implements ServerTickEvent.End {
    }

    abstract static class OfWorld extends EventImpl {
        QServerWorld world;

        public QServerWorld world() {
            return world;
        }

        @Override
        protected void clear() {
            world = null;
        }
    }

    static final class WorldTickStart extends OfWorld implements WorldTickEvent.Start {
    }

    static final class WorldTickEnd extends OfWorld implements WorldTickEvent.End {
    }

    abstract static class OfPlayer extends EventImpl {
        QPlayer player;

        public QPlayer player() {
            return player;
        }

        @Override
        protected void clear() {
            player = null;
        }
    }

    static final class Join extends OfPlayer implements PlayerJoinEvent {
    }

    static final class Leave extends OfPlayer implements PlayerLeaveEvent {
    }
}
