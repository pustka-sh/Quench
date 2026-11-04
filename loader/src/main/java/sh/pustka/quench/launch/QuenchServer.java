package sh.pustka.quench.launch;

/**
 * Dedicated server launch entry: replaces {@code net.minecraft.server.Main} as the main class.
 * It expects the unpacked server jar on the classpath, not Mojang's bundler jar.
 */
public final class QuenchServer {
    private QuenchServer() {
    }

    public static void main(String[] args) throws Throwable {
        Launch.main("server", "net.minecraft.server.Main", GamePatches.server(), args);
    }
}
