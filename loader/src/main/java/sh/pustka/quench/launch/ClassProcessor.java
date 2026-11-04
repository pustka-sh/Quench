package sh.pustka.quench.launch;

/**
 * Changes classes after Quench's own patches, as {@link GameClassLoader} defines them. Mixin plugs
 * in here, and only when some mod uses it, so a game without Mixin mods never starts Mixin.
 */
public interface ClassProcessor {

    /** Returns the class's final bytes, or {@code bytes} itself if nothing changed. */
    byte[] process(String className, byte[] bytes);

    /** Bytes for a class that exists only in the processor, such as one Mixin generates, or null. */
    byte[] generate(String className);
}
