package sh.pustka.quench.api;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import sh.pustka.quench.api.server.QServer;
import sh.pustka.quench.impl.Mods;
import sh.pustka.quench.impl.adapter.ServerAdapter;

/** What Quench knows about the game it runs: its versions, its side, its folders and the mods loaded. */
public final class Quench {
    /**
     * The version of this API. Mods that use only {@code sh.pustka.quench.api} name it in
     * {@code quench.mod.json} as {@code "depends": {"quench-api": "0.1.x"}} instead of a Minecraft
     * version, and keep working on Minecraft releases that a Quench with this API supports.
     */
    public static final String API_VERSION = "0.1.0";

    private Quench() {
    }

    /** Quench's own version, such as {@code 0.1.0}. */
    public static String version() {
        return System.getProperty("quench.version", "dev");
    }

    /** The Minecraft version running, such as {@code 26.3}. */
    public static String minecraftVersion() {
        return System.getProperty("quench.minecraftVersion", "unknown");
    }

    /** The client, or a dedicated server. */
    public static Side side() {
        return Mods.side();
    }

    /**
     * The server running now: a dedicated server from as it starts loading its worlds, or
     * singleplayer's while a world is open. Empty before that, after it stops, and on a client
     * playing on someone else's server.
     */
    public static Optional<QServer> server() {
        return Optional.ofNullable(ServerAdapter.running());
    }

    /** Every mod loaded, in the order they load: a mod's dependencies before it. */
    public static List<ModInfo> mods() {
        return Mods.infos();
    }

    /** The mod with this id, if it's loaded. */
    public static Optional<ModInfo> mod(String id) {
        return Optional.ofNullable(Mods.info(id));
    }

    public static boolean isLoaded(String id) {
        return Mods.info(id) != null;
    }

    /** The game directory: {@code .minecraft} for a player, the server's folder for a server. */
    public static Path gameDir() {
        return Mods.gameDirectory();
    }

    /** The {@code config} folder in the game directory, where mods keep their settings. It may not exist yet. */
    public static Path configDir() {
        return Mods.gameDirectory().resolve("config");
    }

    /** True in a dev run from Tongs, such as {@code runClient}, where the mod being built loads from its build folders. */
    public static boolean isDevelopment() {
        String devMod = System.getProperty("quench.devMod");
        return devMod != null && !devMod.isBlank();
    }
}
