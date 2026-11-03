package sh.pustka.tongs;

import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.Property;

/** The {@code tongs { }} block in a mod's build script. */
public abstract class TongsExtension {

    /** Minecraft version to develop against, e.g. "26.1.2". Required. */
    public abstract Property<String> getMinecraftVersion();

    /** Game directory for run tasks: saves, options and logs. Defaults to {@code run/} in the project. */
    public abstract DirectoryProperty getRunDirectory();

    /** Offline player name for {@code runClient}. Defaults to "Dev". */
    public abstract Property<String> getUsername();
}
