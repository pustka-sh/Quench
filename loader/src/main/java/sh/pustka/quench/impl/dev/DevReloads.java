package sh.pustka.quench.impl.dev;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Map;

import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.impl.Mods;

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
     * After hot reload swapped classes in. A swapped listener needs nothing more: it's bound to its
     * method, which now runs the new code. Content registered straight into vanilla's registries
     * can't be registered again, since they're frozen by now.
     */
    public static void afterSwap(List<String> classes) {
    }

    /**
     * The mod's listener index changed, as Tongs rebuilt it: binds every mod's listeners again with
     * the mod's new ones, so an added listener runs from the next event on.
     *
     * @param listeners as the launch code hands mods over: "method", "event", "priority" and "receiveCancelled"
     */
    public static void rebindListeners(String modId, List<Map<String, Object>> listeners) {
        Mods.replaceListeners(modId, listeners);
        LOGGER.info("Hot reload: bound {}'s event listeners again", modId);
    }
}
