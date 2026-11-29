package sh.pustka.quench.launch;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.net.MalformedURLException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.api.Quench;
import sh.pustka.quench.launch.mixin.MixinSupport;
import sh.pustka.quench.launch.mod.ModCandidate;
import sh.pustka.quench.launch.mod.ModDiscovery;
import sh.pustka.quench.launch.mod.ModLoadingException;
import sh.pustka.quench.launch.mod.ModMetadata;
import sh.pustka.quench.launch.mod.ModResolver;
import sh.pustka.quench.launch.mod.Version;

/**
 * The launch path the client and server entries share: find and check the mods, load the game
 * and mods through {@link GameClassLoader} so classes can be patched, hand the mod list to the
 * game side, then hand over to Minecraft's own main method.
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

    /**
     * When one-click joining restarted the game for a server, the game that started this one is
     * still closing: it's given up to half a minute to exit first, so the two games don't load at once.
     *
     * <p>It's polled rather than waited on with {@code onExit()}: Minecraft's launch arguments
     * include {@code -XX:StackShadowPages=32}, which leaves the JDK's process reaper threads, the
     * ones {@code onExit()} needs, too little stack to run, so {@code onExit()} never completes.
     */
    private static void waitForEarlierGame() {
        String pid = System.getProperty("quench.restart.after");
        if (pid == null) {
            return;
        }
        Optional<ProcessHandle> earlier;
        try {
            earlier = ProcessHandle.of(Long.parseLong(pid));
        } catch (NumberFormatException e) {
            return;
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (earlier.isPresent() && earlier.get().isAlive()) {
            if (System.nanoTime() > deadline) {
                LOGGER.warn("The game that restarted this one hasn't exited after 30 seconds; starting anyway");
                return;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** Runs the game, or logs what's wrong with the mods and exits without starting it. */
    static void main(String side, String minecraftMain, List<ClassPatch> patches, String[] args) throws Throwable {
        try {
            run(side, minecraftMain, patches, args, ClassLoader.getSystemClassLoader());
        } catch (ModLoadingException e) {
            LOGGER.error(e.getMessage());
            System.exit(1);
        }
    }

    /** @param classpath where to look for the game jar; tests pass one holding a fake game */
    static void run(String side, String minecraftMain, List<ClassPatch> patches, String[] args, ClassLoader classpath) throws Throwable {
        waitForEarlierGame();
        String version = Launch.class.getPackage().getImplementationVersion();
        // Game-side code reads the version from here, since it lives in a different class loader
        System.setProperty("quench.version", version != null ? version : "dev");
        LOGGER.info("Quench {} is starting the Minecraft {}", System.getProperty("quench.version"), side);

        URL game = locate(minecraftMain, classpath);
        URL loader = Launch.class.getProtectionDomain().getCodeSource().getLocation();
        Path gameDirectory = gameDirectory(args);
        List<ModCandidate> mods = findMods(side, game, modsRoot(gameDirectory));
        if (mods.stream().anyMatch(mod -> !mod.metadata().mixins().isEmpty())) {
            // Mixin's processor takes a random UUID as it starts, and seeding SecureRandom for it
            // lists the network adapters, about 40 ms. Done here, it's ready by the time Mixin starts
            Thread.ofPlatform().daemon().name("Quench SecureRandom seeding").start(UUID::randomUUID);
        }

        List<URL> urls = new ArrayList<>(List.of(game, loader));
        for (ModCandidate mod : mods) {
            for (Path path : mod.paths()) {
                urls.add(toUrl(path));
            }
        }
        // The cache key covers every mod too, so adding, removing or updating one starts a fresh
        // cache. Not the mod being developed: its classes are never cached, so rebuilding it keeps the cache
        List<Path> devFolders = devFolders(mods);
        TransformCache cache = openCache(urls.stream().filter(url -> !devFolders.contains(toPath(url).toAbsolutePath().normalize())).toList(),
                patches, gameDirectory);
        GameClassLoader classLoader = new GameClassLoader(urls.toArray(URL[]::new), Launch.class.getClassLoader(), patches,
                cache, Boolean.getBoolean("quench.transformCache.verify"), devFolders);
        Thread.currentThread().setContextClassLoader(classLoader);
        handOver(classLoader, side, mods, gameDirectory);
        if (side.equals("client") && !"false".equalsIgnoreCase(System.getProperty("quench.join"))) {
            // For restarting into a server's profile: the game's own arguments, as this launch got them
            classLoader.loadClass("sh.pustka.quench.impl.join.Restart").getMethod("init", List.class).invoke(null, List.of(args));
        }
        startMixin(classLoader, side, mods);
        if (Boolean.getBoolean("quench.hotReload")) {
            HotReload.start(classLoader, gameDirectory, side, devFolders, metadataFiles(mods, devFolders));
        }

        MethodHandle main = MethodHandles.publicLookup().findStatic(
                classLoader.loadClass(minecraftMain), "main", MethodType.methodType(void.class, String[].class));
        main.invokeExact(args);
    }

    /**
     * Where the mods are: the game directory's {@code mods} folder, or with {@code -Dquench.profile},
     * which one-click joining sets as it restarts the game for a server, that server's folder in
     * {@code quench/servers}. Its mod index is kept there too.
     */
    static Path modsRoot(Path gameDirectory) throws ModLoadingException {
        String profile = System.getProperty("quench.profile");
        if (profile == null || profile.isBlank()) {
            return gameDirectory;
        }
        if (!profile.matches("[a-z0-9][a-z0-9._-]{0,63}") || profile.contains("..")) {
            throw new ModLoadingException(List.of("quench.profile must name a folder in quench/servers, such as play.example.com; got \"" + profile + "\""));
        }
        Path root = gameDirectory.resolve("quench").resolve("servers").resolve(profile);
        LOGGER.info("Loading the mods for server profile {}, from {}", profile, root.resolve("mods"));
        return root;
    }

    private static List<ModCandidate> findMods(String side, URL game, Path modsRoot) throws ModLoadingException {
        List<ModCandidate> found = ModDiscovery.discover(modsRoot, System.getProperty(ModDiscovery.DEV_MOD_PROPERTY));
        Version minecraft = minecraftVersion(game);
        if (minecraft != null) {
            // Game-side code reads it from here: Quench.minecraftVersion()
            System.setProperty("quench.minecraftVersion", minecraft.toString());
        }
        List<ModResolver.BuiltIn> builtIns = List.of(
                new ModResolver.BuiltIn("minecraft", "Minecraft", minecraft),
                new ModResolver.BuiltIn("quench", "Quench", Version.parse(System.getProperty("quench.version"))),
                // A constant, so this doesn't load the API's class in the launch class loader
                new ModResolver.BuiltIn("quench-api", "Quench's API", Version.parse(Quench.API_VERSION)),
                new ModResolver.BuiltIn("java", "Java", Version.parse(String.valueOf(Runtime.version().feature()))));
        List<ModCandidate> mods = ModResolver.resolve(found, builtIns, side);

        if (!mods.isEmpty()) {
            StringBuilder list = new StringBuilder();
            for (ModCandidate mod : mods) {
                list.append(list.isEmpty() ? "" : ", ").append(mod.metadata().id()).append(' ').append(mod.metadata().version());
            }
            LOGGER.info("Loading {} {}: {}", mods.size(), mods.size() == 1 ? "mod" : "mods", list);
        }
        warnVersionLocked(mods, minecraft);
        return mods;
    }

    /**
     * A mod that uses Minecraft's own classes or Mixins is tied to the version it was built against,
     * which Tongs records. It may still work on another, so it loads, with a warning that names it.
     */
    private static void warnVersionLocked(List<ModCandidate> mods, Version minecraft) {
        if (minecraft == null) {
            return;
        }
        for (ModCandidate mod : mods) {
            String builtFor = mod.metadata().versionLocked();
            if (builtFor != null && !builtFor.equals(minecraft.toString())) {
                LOGGER.warn("{} was built for Minecraft {} and uses its classes directly, so it may not work on {}; look for an update if it breaks",
                        mod.metadata().name(), builtFor, minecraft);
            }
        }
    }

    /** The folders of the mod being developed, as Tongs passes them in quench.devMod, if that mod loads. */
    private static List<Path> devFolders(List<ModCandidate> mods) {
        String property = System.getProperty(ModDiscovery.DEV_MOD_PROPERTY);
        if (property == null || property.isBlank()) {
            return List.of();
        }
        Set<Path> dev = new HashSet<>();
        for (String path : property.split(File.pathSeparator)) {
            if (!path.isBlank()) {
                dev.add(Path.of(path).toAbsolutePath().normalize());
            }
        }
        for (ModCandidate mod : mods) {
            List<Path> paths = mod.paths().stream().map(path -> path.toAbsolutePath().normalize()).toList();
            if (!paths.isEmpty() && dev.containsAll(paths)) {
                return paths;
            }
        }
        return List.of();
    }

    /** The files the mod being developed has that the game reads only as it starts: its metadata and Mixin configs. */
    private static Set<String> metadataFiles(List<ModCandidate> mods, List<Path> devFolders) {
        Set<String> files = new HashSet<>(Set.of(ModMetadata.FILE));
        for (ModCandidate mod : mods) {
            if (mod.paths().stream().map(path -> path.toAbsolutePath().normalize()).toList().equals(devFolders)) {
                files.addAll(mod.metadata().mixins());
            }
        }
        return files;
    }

    /**
     * Starts Mixin if any mod lists a Mixin config. Mixin is never started otherwise, so a game
     * without Mixin mods doesn't pay for it.
     */
    private static void startMixin(GameClassLoader classLoader, String side, List<ModCandidate> mods) {
        List<MixinSupport.Config> configs = new ArrayList<>();
        for (ModCandidate mod : mods) {
            for (String file : mod.metadata().mixins()) {
                configs.add(new MixinSupport.Config(file, mod.metadata().id(), mod.metadata().name(), mod.paths()));
            }
        }
        if (configs.isEmpty()) {
            return;
        }
        LOGGER.info("Starting Mixin for {} {}", configs.size(), configs.size() == 1 ? "config" : "configs");
        classLoader.process(MixinSupport.start(classLoader, classLoader, side, configs));
    }

    /** Gives the mod list to the game side's Mods class, using only JDK types since it lives in another class loader. */
    private static void handOver(GameClassLoader classLoader, String side, List<ModCandidate> mods, Path gameDirectory) throws ReflectiveOperationException {
        List<Map<String, Object>> data = new ArrayList<>();
        for (ModCandidate mod : mods) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("id", mod.metadata().id());
            entry.put("name", mod.metadata().name());
            entry.put("version", mod.metadata().version().toString());
            entry.put("environment", mod.metadata().environment());
            entry.put("entrypoints", mod.metadata().entrypoints());
            entry.put("paths", mod.paths().stream().map(path -> path.toAbsolutePath().toString()).toList());
            entry.put("mixins", mod.metadata().mixins());
            List<Map<String, Object>> listeners = new ArrayList<>();
            for (ModMetadata.Listener listener : mod.metadata().listeners()) {
                listeners.add(Map.of("method", listener.method(), "event", listener.event(), "priority", listener.priority(),
                        "receiveCancelled", listener.receiveCancelled()));
            }
            entry.put("listeners", listeners);
            entry.put("content", mod.metadata().content());
            if (listeners.isEmpty() && !mod.metadata().listenerClasses().isEmpty()) {
                LOGGER.warn("{} lists listener classes, but Quench only binds the listeners Tongs indexes as it builds a mod; "
                        + "rebuild it with Tongs", mod.metadata().name());
            }
            data.add(entry);
        }
        classLoader.loadClass("sh.pustka.quench.impl.Mods").getMethod("init", String.class, List.class, String.class)
                .invoke(null, side, data, gameDirectory.toString());
    }

    /** The version in the game jar's version.json, or null if it has none. */
    private static Version minecraftVersion(URL game) {
        Path path = toPath(game);
        try {
            String json;
            if (Files.isDirectory(path)) {
                Path file = path.resolve("version.json");
                json = Files.isRegularFile(file) ? Files.readString(file) : null;
            } else {
                try (ZipFile zip = new ZipFile(path.toFile())) {
                    ZipEntry entry = zip.getEntry("version.json");
                    if (entry == null) {
                        json = null;
                    } else {
                        try (InputStream in = zip.getInputStream(entry)) {
                            json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                        }
                    }
                }
            }
            return json == null ? null : Version.parse(JsonParser.parseString(json).getAsJsonObject().get("id").getAsString());
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Couldn't read Minecraft's version from {}", path, e);
            return null;
        }
    }

    /** Opens the cache for this exact game, loader, mods and set of patches, and saves it when the game exits. */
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

    private static URL toUrl(Path path) {
        try {
            return path.toUri().toURL();
        } catch (MalformedURLException e) {
            throw new UncheckedIOException(e);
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
