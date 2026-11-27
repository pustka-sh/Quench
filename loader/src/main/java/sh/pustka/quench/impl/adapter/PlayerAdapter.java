package sh.pustka.quench.impl.adapter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;

import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.item.QFood;
import sh.pustka.quench.api.world.QPos;

/** Players are Minecraft's {@code Player}s: {@code ServerPlayer} on the server, its client players on the client. */
public final class PlayerAdapter {
    /**
     * 26.3 keeps food exhaustion in a private field with no getter. Quench's code shares the game's
     * class loader and module, so it reads the field directly; a static final handle is as cheap as
     * a getter once compiled.
     */
    private static final VarHandle EXHAUSTION;

    static {
        try {
            EXHAUSTION = MethodHandles.privateLookupIn(FoodData.class, MethodHandles.lookup())
                    .findVarHandle(FoodData.class, "exhaustionLevel", float.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private PlayerAdapter() {
    }

    static Player vanilla(QPlayer player) {
        return (Player) (Object) player;
    }

    public static String name(QPlayer player) {
        return vanilla(player).getGameProfile().name();
    }

    public static boolean isCreative(QPlayer player) {
        return vanilla(player).isCreative();
    }

    public static boolean isSpectator(QPlayer player) {
        return vanilla(player).isSpectator();
    }

    public static int foodLevel(QPlayer player) {
        return vanilla(player).getFoodData().getFoodLevel();
    }

    public static float saturation(QPlayer player) {
        return vanilla(player).getFoodData().getSaturationLevel();
    }

    public static float exhaustion(QPlayer player) {
        return (float) EXHAUSTION.get(vanilla(player).getFoodData());
    }

    public static void sendMessage(QPlayer player, String message) {
        vanilla(player).sendSystemMessage(Component.literal(message));
    }

    public static boolean breakBlock(QPlayer player, QPos pos) {
        if (!(vanilla(player) instanceof ServerPlayer serverPlayer)) {
            throw new IllegalStateException("Only the server can break blocks for a player; this is " + name(player) + " on the client");
        }
        return serverPlayer.gameMode.destroyBlock(PosAdapter.vanilla(pos));
    }

    public static boolean canEat(QPlayer player, QFood food) {
        return vanilla(player).canEat(food.canAlwaysEat());
    }
}
