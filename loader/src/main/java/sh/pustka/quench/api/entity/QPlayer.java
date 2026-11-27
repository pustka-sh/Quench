package sh.pustka.quench.api.entity;

import sh.pustka.quench.api.item.QFood;
import sh.pustka.quench.api.world.QPos;
import sh.pustka.quench.impl.adapter.PlayerAdapter;

/**
 * A player. On the server, each one online; on the client, the player using it and the others it can
 * see. The server's players are the ones that count: what a client shows of them can lag behind.
 */
public interface QPlayer extends QLivingEntity {
    /** Their account's name, such as {@code Dev}. */
    default String name() {
        return PlayerAdapter.name(this);
    }

    default boolean isCreative() {
        return PlayerAdapter.isCreative(this);
    }

    default boolean isSpectator() {
        return PlayerAdapter.isSpectator(this);
    }

    /** How full they are, 0 to 20: each drumstick on the bar is 2. */
    default int foodLevel() {
        return PlayerAdapter.foodLevel(this);
    }

    /** Saturation, 0 up to their food level: spent before food, and the client is told it. */
    default float saturation() {
        return PlayerAdapter.saturation(this);
    }

    /**
     * Exhaustion, 0 to 4: running, jumping and fighting add to it, and at 4 it uses up one point of
     * saturation or food. Minecraft doesn't send it to clients, so on the client it's only right in
     * singleplayer.
     */
    default float exhaustion() {
        return PlayerAdapter.exhaustion(this);
    }

    /**
     * Whether they can eat the food now: while they're hungry, at any time for food that can always
     * be eaten, and always in creative mode.
     */
    default boolean canEat(QFood food) {
        return PlayerAdapter.canEat(this, food);
    }

    /** Shows them a line in chat. On the client, only for the player using it. */
    default void sendMessage(String message) {
        PlayerAdapter.sendMessage(this, message);
    }

    /**
     * Breaks the block as if they had mined it: with their tool, its enchantments, wear and drops,
     * and their game mode's rules. Only on the server.
     *
     * @return false if they couldn't break it, such as in adventure mode
     */
    default boolean breakBlock(QPos pos) {
        return PlayerAdapter.breakBlock(this, pos);
    }
}
