package sh.pustka.quench.impl.adapter;

import net.minecraft.client.Minecraft;

import sh.pustka.quench.api.Side;
import sh.pustka.quench.api.client.QClient;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.world.QWorld;
import sh.pustka.quench.impl.Mods;

/** The client is Minecraft's {@code Minecraft}, which a dedicated server doesn't have at all. */
public final class ClientAdapter {
    private ClientAdapter() {
    }

    static Minecraft vanilla(QClient client) {
        return (Minecraft) (Object) client;
    }

    /** Checked before touching {@code Minecraft}, which isn't in a dedicated server's jar. */
    public static QClient client() {
        if (Mods.side() != Side.CLIENT) {
            throw new IllegalStateException("A dedicated server has no client; check Quench.side() first");
        }
        return (QClient) (Object) Minecraft.getInstance();
    }

    public static QWorld world(QClient client) {
        return (QWorld) (Object) vanilla(client).level;
    }

    public static QPlayer player(QClient client) {
        return (QPlayer) (Object) vanilla(client).player;
    }

    public static boolean isShiftDown(QClient client) {
        return vanilla(client).hasShiftDown();
    }

    public static boolean isControlDown(QClient client) {
        return vanilla(client).hasControlDown();
    }

    public static int hudTicks(QClient client) {
        return vanilla(client).gui.hud.getGuiTicks();
    }

    public static int textWidth(QClient client, String text) {
        return vanilla(client).font.width(text);
    }
}
