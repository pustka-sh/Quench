package sh.pustka.quench.launch;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;

/**
 * What code outside {@link GameClassLoader}, such as Mixin's service, may ask of it besides
 * loading classes: reads that go straight to the right jar, never through the class path.
 */
public interface GameAccess {

    /** Whether the game class loader has already defined a class. */
    boolean hasLoaded(String className);

    /** A class's bytes as they are in its jar, before any patch, or null if there's no such class. */
    byte[] originalBytes(String className) throws ClassNotFoundException, IOException;

    /** A file in one of the game's own jars or folders, read from there alone, or null if it isn't there. */
    InputStream open(Path source, String name) throws IOException;
}
