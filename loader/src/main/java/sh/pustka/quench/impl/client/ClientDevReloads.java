package sh.pustka.quench.impl.client;

import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Hot reload's client side: reloads resources, mods' assets included, as F3+T does. Only reached in development. */
public final class ClientDevReloads {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");

    private ClientDevReloads() {
    }

    /** @return false if the client hasn't started yet */
    public static boolean reloadAssets() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) {
            return false;
        }
        minecraft.execute(() -> {
            LOGGER.info("Hot reload: reloading resources");
            minecraft.reloadResourcePacks();
        });
        return true;
    }
}
