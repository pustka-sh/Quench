package sh.pustka.quench.launch;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.net.URL;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Client launch entry: replaces {@code net.minecraft.client.main.Main} as the main class,
 * loads the game through {@link GameClassLoader} so its classes can be patched, then hands
 * over to Minecraft's own main method.
 */
public final class QuenchClient {
    private static final String MINECRAFT_MAIN = "net.minecraft.client.main.Main";

    private QuenchClient() {
    }

    public static void main(String[] args) throws Throwable {
        String version = QuenchClient.class.getPackage().getImplementationVersion();
        // Game-side code reads the version from here, since it lives in a different class loader
        System.setProperty("quench.version", version != null ? version : "dev");
        Logger logger = LoggerFactory.getLogger("Quench");
        logger.info("Quench {} is starting Minecraft", System.getProperty("quench.version"));

        URL game = locate(MINECRAFT_MAIN);
        URL loader = QuenchClient.class.getProtectionDomain().getCodeSource().getLocation();
        GameClassLoader classLoader = new GameClassLoader(new URL[] {game, loader}, QuenchClient.class.getClassLoader(), ClientPatches.all());
        Thread.currentThread().setContextClassLoader(classLoader);

        MethodHandle main = MethodHandles.publicLookup().findStatic(
                classLoader.loadClass(MINECRAFT_MAIN), "main", MethodType.methodType(void.class, String[].class));
        main.invokeExact(args);
    }

    /** The jar or directory on the classpath that holds the class. */
    private static URL locate(String className) {
        String path = className.replace('.', '/') + ".class";
        URL url = ClassLoader.getSystemResource(path);
        if (url == null) {
            throw new IllegalStateException("Minecraft isn't on the classpath: " + className + " not found");
        }
        return GameClassLoader.codeSourceOf(url, path);
    }
}
