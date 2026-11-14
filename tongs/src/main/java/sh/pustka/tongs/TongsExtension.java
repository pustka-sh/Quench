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
}
