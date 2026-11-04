package sh.pustka.quench.api;

/**
 * A mod's dedicated server entrypoint, listed under {@code "entrypoints": {"server": [...]}}. It
 * runs only on a dedicated server, after every mod's {@link ModInitializer}; singleplayer's
 * built-in server doesn't run it.
 */
public interface DedicatedServerModInitializer {
    void onInitializeServer();
}
