package sh.pustka.tongs;

import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.Property;

/** The {@code tongs { }} block in a mod's build script. */
public abstract class TongsExtension {

    /** Minecraft version to develop against, e.g. "26.1.2". Required. */
    public abstract Property<String> getMinecraftVersion();

    /** Game directory for run tasks: saves, options and logs. Defaults to {@code run/} in the project. */
    public abstract DirectoryProperty getRunDirectory();

    /** Server directory for {@code runServer}: world, server.properties and eula.txt. Defaults to {@code server/} inside the run directory. */
    public abstract DirectoryProperty getServerRunDirectory();

    /** Offline player name for {@code runClient}. Defaults to "Dev". */
    public abstract Property<String> getUsername();

    /**
     * Whether the built {@code quench.mod.json} lists, as entrypoints, the mod's classes that
     * implement {@code ModInitializer}, {@code ClientModInitializer} or
     * {@code DedicatedServerModInitializer} but aren't listed by hand. Defaults to true.
     */
    public abstract Property<Boolean> getGenerateEntrypoints();

    /**
     * Whether builds and runs use the copies of Minecraft's jars whose line numbers match the
     * sources {@code genSources} makes, once it has made them, so a debugger stopped in Minecraft's
     * code shows the right line. Defaults to true for mods, projects with a {@code quench.mod.json},
     * and false otherwise, so the benchmarks keep running Mojang's jars exactly as they are.
     */
    public abstract Property<Boolean> getMatchSourceLines();

    /**
     * Whether dev runs start Quench's hot reload, which the {@code reload} task drives: changed
     * classes, Mixins, assets and data swap into the running game. Defaults to true for mods.
     * Development only: it's never part of a player's game.
     */
    public abstract Property<Boolean> getHotReload();

    /**
     * Whether hot reload runs the game on a JetBrains Runtime with enhanced class redefinition, so
     * new fields, methods and lambdas swap in too, not only changed method bodies. Defaults to true.
     */
    public abstract Property<Boolean> getEnhancedHotReload();

    /**
     * The JetBrains Runtime to run the game on for enhanced hot reload, as a Java home folder.
     * Unset, Tongs uses one installed with IntelliJ IDEA, or one Gradle's toolchains download.
     */
    public abstract DirectoryProperty getJetbrainsRuntime();
}
