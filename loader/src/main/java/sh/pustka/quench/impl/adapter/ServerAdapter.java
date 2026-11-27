package sh.pustka.quench.impl.adapter;

import java.util.List;
import java.util.Optional;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.gamerules.GameRule;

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

    public static boolean booleanRule(QServer server, QId rule) {
        return rule(server, rule, Boolean.class, "on or off");
    }

    public static int intRule(QServer server, QId rule) {
        return rule(server, rule, Integer.class, "a number");
    }

    /** 26.3's game rules are registered by id, and each knows its type by its default value's. */
    private static <T> T rule(QServer server, QId id, Class<T> type, String kind) {
        Optional<Holder.Reference<GameRule<?>>> rule = BuiltInRegistries.GAME_RULE.get(IdAdapter.vanilla(id));
        if (rule.isEmpty()) {
            throw new IllegalArgumentException("There's no game rule " + id);
        }
        GameRule<?> gameRule = rule.get().value();
        if (gameRule.valueClass() != type) {
            throw new IllegalArgumentException("The game rule " + id + " isn't " + kind);
        }
        return type.cast(vanilla(server).getGameRules().get(gameRule));
    }
}
