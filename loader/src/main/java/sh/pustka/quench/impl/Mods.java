package sh.pustka.quench.impl;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.api.ClientModInitializer;
import sh.pustka.quench.api.DedicatedServerModInitializer;
import sh.pustka.quench.api.ModInfo;
import sh.pustka.quench.api.ModInitializer;
import sh.pustka.quench.api.Side;
import sh.pustka.quench.api.event.Priority;
import sh.pustka.quench.impl.event.Events;
import sh.pustka.quench.impl.anneal.Anneal;
import sh.pustka.quench.impl.content.Content;
import sh.pustka.quench.impl.join.JoinServer;

/**
 * The loaded mods, on the game side of the class loader split, where mod classes can be created.
 * The launch code hands them over with {@link #init} before Minecraft starts. Then, during
 * Minecraft's bootstrap:
 * <ol>
 *   <li>{@link #onRegistries()}, just before the built-in registries freeze, registers Quench's own
 *       content and runs every main entrypoint, so mods can register blocks and items;</li>
 *   <li>{@link #onBootstrap()}, once the bootstrap is done, runs the side's own entrypoints.</li>
 * </ol>
 */
public final class Mods {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");

    /**
     * One loaded mod, which the API shows as a {@link ModInfo}.
     *
     * @param paths       the mod's jar, or in development its classes and resources folders
     * @param mixins      the mod's Mixin config files
     * @param environment {@code *}, {@code client} or {@code server}: where the mod runs, which
     *                    decides whether a server's players need it
     */
    public record LoadedMod(String id, String name, String version, Map<String, List<String>> entrypoints, List<Path> paths,
                            List<String> mixins, List<Events.Entry> listeners, List<String> content, String environment) implements ModInfo {
    }

    private static List<LoadedMod> mods = List.of();
    private static Map<String, LoadedMod> byId = Map.of();
    private static String side = "client";
    private static Path gameDirectory = Path.of("").toAbsolutePath();
    private static boolean mainRan;
    private static boolean sideRan;

    private Mods() {
    }

    /** {@link #init(String, List, String)} with the working directory as the game directory. */
    public static void init(String side, List<Map<String, Object>> loaded) {
        init(side, loaded, Path.of("").toAbsolutePath().toString());
    }

    /**
     * Called by the launch code, through reflection and with only JDK types, since it runs in the
     * other class loader. Each map has "id", "name", "version", "environment", "entrypoints",
     * "paths", as absolute path strings, and "mixins", the mod's Mixin config files.
     */
    @SuppressWarnings("unchecked")
    public static synchronized void init(String side, List<Map<String, Object>> loaded, String gameDirectory) {
        Mods.side = side;
        Mods.gameDirectory = Path.of(gameDirectory);
        List<LoadedMod> list = new ArrayList<>();
        Map<String, LoadedMod> ids = new HashMap<>();
        for (Map<String, Object> mod : loaded) {
            List<Path> paths = ((List<String>) mod.getOrDefault("paths", List.of())).stream().map(Path::of).toList();
            String id = (String) mod.get("id");
            String name = (String) mod.get("name");
            LoadedMod loadedMod = new LoadedMod(id, name, (String) mod.get("version"),
                    (Map<String, List<String>>) mod.get("entrypoints"), paths, List.copyOf((List<String>) mod.getOrDefault("mixins", List.of())),
                    listeners(id, name, (List<Map<String, Object>>) mod.getOrDefault("listeners", List.of())),
                    List.copyOf((List<String>) mod.getOrDefault("content", List.of())), (String) mod.getOrDefault("environment", "*"));
            list.add(loadedMod);
            ids.put(loadedMod.id(), loadedMod);
        }
        mods = List.copyOf(list);
        byId = Map.copyOf(ids);
    }

    /** A mod's listener index, as the launch code hands it over in maps. */
    private static List<Events.Entry> listeners(String id, String name, List<Map<String, Object>> maps) {
        List<Events.Entry> listeners = new ArrayList<>();
        for (Map<String, Object> listener : maps) {
            listeners.add(new Events.Entry(id, name, (String) listener.get("method"), (String) listener.get("event"),
                    Priority.valueOf(((String) listener.get("priority")).toUpperCase(Locale.ROOT)), (Boolean) listener.get("receiveCancelled")));
        }
        return List.copyOf(listeners);
    }

    /** Hot reload's: the mod's listener index changed, so its listeners and every other mod's are bound again. */
    public static synchronized void replaceListeners(String id, List<Map<String, Object>> maps) {
        List<LoadedMod> list = new ArrayList<>(mods);
        for (int i = 0; i < list.size(); i++) {
            LoadedMod mod = list.get(i);
            if (mod.id().equals(id)) {
                list.set(i, new LoadedMod(mod.id(), mod.name(), mod.version(), mod.entrypoints(), mod.paths(), mod.mixins(),
                        listeners(mod.id(), mod.name(), maps), mod.content(), mod.environment()));
            }
        }
        mods = List.copyOf(list);
        Map<String, LoadedMod> ids = new HashMap<>();
        mods.forEach(mod -> ids.put(mod.id(), mod));
        byId = Map.copyOf(ids);
        bindListeners();
    }

    public static List<LoadedMod> all() {
        return mods;
    }

    /** The same list, as the API's type. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static List<ModInfo> infos() {
        return (List) mods;
    }

    /** The loaded mod with this id, or null. */
    public static LoadedMod info(String id) {
        return byId.get(id);
    }

    public static Side side() {
        return side.equals("client") ? Side.CLIENT : Side.SERVER;
    }

    public static Path gameDirectory() {
        return gameDirectory;
    }

    /** Runs just before Minecraft freezes its built-in registries; later calls do nothing. */
    public static synchronized void onRegistries() {
        if (mainRan) {
            return;
        }
        // Checked here, not inside Anneal, so turning it off never loads Anneal's classes; the
        // launch code then leaves out Anneal's patches too
        if (!"false".equalsIgnoreCase(System.getProperty("quench.anneal"))) {
            Anneal.registerContent();
        }
        // Before any main entrypoint, so mods' code can use every mod's content
        Content.registerAll(mods);
        runMain();
        numberStates();
    }

    /** Gives what Quench and mods registered its state numbers; see {@link StateIds}. */
    private static void numberStates() {
        // Quench's own tests run against a stand-in game whose registries hold no blocks
        try {
            Class.forName("net.minecraft.core.registries.BuiltInRegistries", false, Mods.class.getClassLoader()).getField("BLOCK");
        } catch (ReflectiveOperationException e) {
            return;
        }
        StateIds.addMissing();
    }

    /** Runs once Minecraft's bootstrap has finished; later calls do nothing. */
    public static synchronized void onBootstrap() {
        if (sideRan) {
            return;
        }
        if (!mainRan) {
            // The registry hook didn't apply, so this Minecraft version probably changed it. Main
            // entrypoints still run, but registering content from them will fail.
            LOGGER.warn("Running main entrypoints after the registries froze; mods can't register blocks or items");
            runMain();
            numberStates();
        }
        sideRan = true;
        // Checked here, as Anneal is, so turning joining off never loads its classes
        if (!"false".equalsIgnoreCase(System.getProperty("quench.join"))) {
            JoinServer.onBootstrap(!side.equals("client"));
        }
        if (side.equals("client")) {
            run("client", ClientModInitializer.class, ClientModInitializer::onInitializeClient);
        } else {
            run("server", DedicatedServerModInitializer.class, DedicatedServerModInitializer::onInitializeServer);
        }
        if (!mods.isEmpty()) {
            LOGGER.info("Initialized {} {}", mods.size(), mods.size() == 1 ? "mod" : "mods");
        }
    }

    private static void runMain() {
        mainRan = true;
        run("main", ModInitializer.class, ModInitializer::onInitialize);
        bindListeners();
    }

    /** Binds every mod's listeners from their index; hot reload calls it again after a mod's listeners change. */
    public static synchronized void bindListeners() {
        List<Events.Entry> entries = new ArrayList<>();
        mods.forEach(mod -> entries.addAll(mod.listeners()));
        int bound = Events.bind(entries, side.equals("client"), Mods.class.getClassLoader());
        if (bound > 0) {
            LOGGER.info("Bound {} event {}", bound, bound == 1 ? "listener" : "listeners");
        }
    }

    private static <T> void run(String kind, Class<T> type, Consumer<T> call) {
        for (LoadedMod mod : mods) {
            for (String className : mod.entrypoints().getOrDefault(kind, List.of())) {
                T entrypoint;
                try {
                    Class<?> loaded = Class.forName(className, true, Mods.class.getClassLoader());
                    if (!type.isAssignableFrom(loaded)) {
                        throw new ModEntrypointException(mod.id(), mod.name() + "'s " + kind + " entrypoint " + className
                                + " doesn't implement " + type.getSimpleName(), null);
                    }
                    entrypoint = type.cast(loaded.getDeclaredConstructor().newInstance());
                } catch (ModEntrypointException e) {
                    throw e;
                } catch (ReflectiveOperationException | LinkageError e) {
                    throw new ModEntrypointException(mod.id(), mod.name() + " (" + mod.id() + ") failed to load its " + kind
                            + " entrypoint " + className, e);
                }
                try {
                    call.accept(entrypoint);
                } catch (RuntimeException | LinkageError e) {
                    // Named here so the crash report says which mod to update or remove
                    throw new ModEntrypointException(mod.id(), mod.name() + " (" + mod.id() + ") crashed in its " + kind
                            + " entrypoint " + className, e);
                }
            }
        }
    }

    /** A mod's entrypoint failed; the message names the mod, and crash reports blame it. */
    public static final class ModEntrypointException extends RuntimeException {
        private final String modId;

        public ModEntrypointException(String modId, String message, Throwable cause) {
            super(message, cause);
            this.modId = modId;
        }

        public String modId() {
            return modId;
        }
    }
}
