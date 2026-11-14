package sh.pustka.quench.impl.dev;

import java.lang.ref.WeakReference;
import java.util.List;

import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Hot reload's game side, for both sides: reloads data packs on the running server, and is
 * where swapped classes' event listeners and registrations will be bound again once Quench has
 * events and its own registration API. Only reached in development, with hot reload on.
 */
public final class DevReloads {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    private static volatile WeakReference<MinecraftServer> server = new WeakReference<>(null);

    private DevReloads() {
    }

    /** From Quench's dev-only patch, as a server, integrated or dedicated, loads its world. */
    public static void onServerStarting(MinecraftServer starting) {
        server = new WeakReference<>(starting);
    }

    /**
     * Reloads the running server's data packs, mods' data included, as {@code /reload} does.
     *
     * @return false if no server is running
     */
    public static boolean reloadData() {
        MinecraftServer running = server.get();
        if (running == null || !running.isRunning()) {
            return false;
        }
        running.execute(() -> {
            LOGGER.info("Hot reload: reloading data packs");
            running.reloadResources(running.getPackRepository().getSelectedIds()).exceptionally(failure -> {
                LOGGER.warn("Hot reload: reloading data packs failed", failure);
                return null;
            });
        });
        return true;
    }

    /**
     * After hot reload swapped classes in. Re-running changed classes' registrations and binding
     * their event listeners again goes here, once Quench has events and registration of its own;
     * vanilla's registries are frozen by now, so content registered straight into them can't be.
     */
    public static void afterSwap(List<String> classes) {
    }
}
