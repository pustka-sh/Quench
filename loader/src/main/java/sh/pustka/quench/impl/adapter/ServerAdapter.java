package sh.pustka.quench.impl.adapter;

import java.util.List;
import java.util.Optional;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.server.QServer;
import sh.pustka.quench.api.world.QServerWorld;
import sh.pustka.quench.impl.event.ServerHooks;

/** Servers are Minecraft's {@code MinecraftServer}s: the dedicated server, or the client's integrated one. */
public final class ServerAdapter {
    private ServerAdapter() {
    }

    static MinecraftServer vanilla(QServer server) {
        return (MinecraftServer) (Object) server;
    }

    static QServer api(MinecraftServer server) {
        return (QServer) (Object) server;
    }

    /** The server running now, as Quench's patches saw it start and stop, or null. */
    public static QServer running() {
        return api(ServerHooks.running());
    }

    @SuppressWarnings("unchecked")
    public static Iterable<? extends QServerWorld> worlds(QServer server) {
        return (Iterable<? extends QServerWorld>) (Iterable<?>) vanilla(server).getAllLevels();
    }

    public static QServerWorld overworld(QServer server) {
        return (QServerWorld) (Object) vanilla(server).overworld();
    }

    public static Optional<QServerWorld> world(QServer server, QId dimension) {
        return Optional.ofNullable((QServerWorld) (Object) vanilla(server).getLevel(ResourceKey.create(Registries.DIMENSION, IdAdapter.vanilla(dimension))));
    }

    @SuppressWarnings("unchecked")
    public static List<? extends QPlayer> players(QServer server) {
        return (List<? extends QPlayer>) (List<?>) vanilla(server).getPlayerList().getPlayers();
    }

    public static int tickCount(QServer server) {
        return vanilla(server).getTickCount();
    }

    public static boolean isDedicated(QServer server) {
        return vanilla(server).isDedicatedServer();
    }

    public static boolean isOnServerThread(QServer server) {
        return vanilla(server).isSameThread();
    }

    public static void execute(QServer server, Runnable task) {
        vanilla(server).execute(task);
    }
}
