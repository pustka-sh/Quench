package sh.pustka.quench.impl.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.Component;

/** Tells the player about Anneal's world backups, with the same toast vanilla's own backups use. */
public final class BackupToasts {
    private BackupToasts() {
    }

    /** Safe to call from the integrated server's thread; the toast goes up on the client's. */
    public static void show(String title, String message) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(() -> SystemToast.add(minecraft.gui.toastManager(), SystemToast.SystemToastId.WORLD_BACKUP,
                Component.literal(title), Component.literal(message)));
    }
}
