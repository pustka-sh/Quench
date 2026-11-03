package sh.pustka.quench.launch;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.net.URL;
import java.util.List;

import org.slf4j.LoggerFactory;

/**
 * The launch path the client and server entries share: load the game through
 * {@link GameClassLoader} so its classes can be patched, then hand over to Minecraft's own
 * main method.
 */
final class Launch {
    private Launch() {
    }

    static void run(String side, String minecraftMain, List<ClassPatch> patches, String[] args) throws Throwable {
        run(side, minecraftMain, patches, args, ClassLoader.getSystemClassLoader());
    }

    /** @param classpath where to look for the game jar; tests pass one holding a fake game */
    static void run(String side, String minecraftMain, List<ClassPatch> patches, String[] args, ClassLoader classpath) throws Throwable {
        String version = Launch.class.getPackage().getImplementationVersion();
        // Game-side code reads the version from here, since it lives in a different class loader
        System.setProperty("quench.version", version != null ? version : "dev");
        LoggerFactory.getLogger("Quench").info("Quench {} is starting the Minecraft {}", System.getProperty("quench.version"), side);

        URL game = locate(minecraftMain, classpath);
        URL loader = Launch.class.getProtectionDomain().getCodeSource().getLocation();
        GameClassLoader classLoader = new GameClassLoader(new URL[] {game, loader}, Launch.class.getClassLoader(), patches);
        Thread.currentThread().setContextClassLoader(classLoader);

        MethodHandle main = MethodHandles.publicLookup().findStatic(
                classLoader.loadClass(minecraftMain), "main", MethodType.methodType(void.class, String[].class));
        main.invokeExact(args);
    }

    /** The jar or directory on the classpath that holds the class. */
    private static URL locate(String className, ClassLoader classpath) {
        String path = className.replace('.', '/') + ".class";
        URL url = classpath.getResource(path);
        if (url == null) {
            throw new IllegalStateException("Minecraft isn't on the classpath: " + className + " not found");
        }
        return GameClassLoader.codeSourceOf(url, path);
    }
}
