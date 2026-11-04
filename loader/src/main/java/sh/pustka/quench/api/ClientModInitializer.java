package sh.pustka.quench.api;

/**
 * A mod's client entrypoint, listed under {@code "entrypoints": {"client": [...]}}. It runs only on
 * the client, after every mod's {@link ModInitializer}. Client classes never load on a dedicated
 * server, so client-only code belongs here.
 */
public interface ClientModInitializer {
    void onInitializeClient();
}
