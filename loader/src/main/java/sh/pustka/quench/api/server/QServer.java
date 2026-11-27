package sh.pustka.quench.api.server;

import java.util.List;
import java.util.Optional;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.world.QServerWorld;
import sh.pustka.quench.impl.adapter.ServerAdapter;

/** A running server: a dedicated one, or the one the client runs for singleplayer. */
public interface QServer {
    /** Every dimension, the overworld first. */
    default Iterable<? extends QServerWorld> worlds() {
        return ServerAdapter.worlds(this);
    }

    default QServerWorld overworld() {
        return ServerAdapter.overworld(this);
    }

    /** The dimension with this id, such as {@code minecraft:the_nether}, if the server has it. */
    default Optional<QServerWorld> world(QId dimension) {
        return ServerAdapter.world(this, dimension);
    }

    /** Everyone online, as a live list Minecraft keeps; don't change it. */
    default List<? extends QPlayer> players() {
        return ServerAdapter.players(this);
    }

    /**
     * A game rule that's on or off, such as {@code minecraft:natural_health_regeneration}, as
     * {@code /gamerule} sets it. Every dimension shares the server's rules.
     *
     * @throws IllegalArgumentException for a rule there isn't, or one that's a number
     */
    default boolean booleanRule(QId rule) {
        return ServerAdapter.booleanRule(this, rule);
    }

    /**
     * A game rule that's a number, such as {@code minecraft:random_tick_speed}.
     *
     * @throws IllegalArgumentException for a rule there isn't, or one that's on or off
     */
    default int intRule(QId rule) {
        return ServerAdapter.intRule(this, rule);
    }

    /** How many ticks the server has run since it started. */
    default int tickCount() {
        return ServerAdapter.tickCount(this);
    }

    /** True for a dedicated server, false for singleplayer's. */
    default boolean isDedicated() {
        return ServerAdapter.isDedicated(this);
    }

    /** True if this is the server thread, the one that runs ticks and changes worlds. */
    default boolean isOnServerThread() {
        return ServerAdapter.isOnServerThread(this);
    }

    /** Runs the task on the server thread: at once if this is it, otherwise as soon as it can. */
    default void execute(Runnable task) {
        ServerAdapter.execute(this, task);
    }
}
