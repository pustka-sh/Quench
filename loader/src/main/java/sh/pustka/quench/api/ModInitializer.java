package sh.pustka.quench.api;

/**
 * A mod's main entrypoint, run on both the client and the dedicated server. List the class under
 * {@code "entrypoints": {"main": [...]}} in {@code quench.mod.json}; it needs a public no-argument
 * constructor.
 *
 * <p>It runs once Minecraft's bootstrap has finished, so built-in registries exist, and before
 * the game window opens or the server starts.
 */
public interface ModInitializer {
    void onInitialize();
}
