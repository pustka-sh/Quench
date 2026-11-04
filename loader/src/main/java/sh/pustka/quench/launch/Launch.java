package sh.pustka.quench.launch;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Path;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The launch path the client and server entries share: load the game through
 * {@link GameClassLoader} so its classes can be patched, then hand over to Minecraft's own
 * main method.
 *
 * <p>System properties: {@code quench.transformCache=false} turns the transform cache off,
 * {@code quench.transformCache.fullHash=true} fingerprints jars by their SHA-256 instead of
 * size and modification time, and {@code quench.transformCache.verify=true} patches every class
 * anyway and reports cached bytes that differ.
 */
final class Launch {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");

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
        LOGGER.info("Quench {} is starting the Minecraft {}", System.getProperty("quench.version"), side);

        URL game = locate(minecraftMain, classpath);
        URL loader = Launch.class.getProtectionDomain().getCodeSource().getLocation();
        TransformCache cache = openCache(List.of(game, loader), patches, gameDirectory(args));
        GameClassLoader classLoader = new GameClassLoader(new URL[] {game, loader}, Launch.class.getClassLoader(), patches,
                cache, Boolean.getBoolean("quench.transformCache.verify"));
        Thread.currentThread().setContextClassLoader(classLoader);

        MethodHandle main = MethodHandles.publicLookup().findStatic(
                classLoader.loadClass(minecraftMain), "main", MethodType.methodType(void.class, String[].class));
        main.invokeExact(args);
    }

    /** Opens the cache for this exact game, loader and set of patches, and saves it when the game exits. */
    static TransformCache openCache(List<URL> sources, List<ClassPatch> patches, Path gameDirectory) {
        if ("false".equalsIgnoreCase(System.getProperty("quench.transformCache"))) {
            LOGGER.info("Transform cache is off");
            return TransformCache.disabled();
        }
        try {
            List<Path> paths = sources.stream().map(Launch::toPath).toList();
            String key = TransformCache.key(paths, patches, Boolean.getBoolean("quench.transformCache.fullHash"));
            TransformCache cache = TransformCache.open(gameDirectory.resolve(".quench").resolve("cache").resolve("transform"), key);
            Runtime.getRuntime().addShutdownHook(new Thread(cache::save, "Quench transform cache"));
            return cache;
        } catch (RuntimeException e) {
            LOGGER.warn("Couldn't set up the transform cache; continuing without it", e);
            return TransformCache.disabled();
        }
    }

    /** The client's --gameDir, or the working directory, where the server keeps its files. */
    private static Path gameDirectory(String[] args) {
        for (int i = 0; i + 1 < args.length; i++) {
            if (args[i].equals("--gameDir")) {
                return Path.of(args[i + 1]).toAbsolutePath();
            }
        }
        return Path.of("").toAbsolutePath();
    }

    private static Path toPath(URL url) {
        try {
            return Path.of(url.toURI());
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Not a file: " + url, e);
        }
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
