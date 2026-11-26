package sh.pustka.quench.api;

/** A loaded mod, as its {@code quench.mod.json} describes it. */
public interface ModInfo {
    /** The mod's id, such as {@code examplemod}. */
    String id();

    /** Its name, or its id if {@code quench.mod.json} gives none. */
    String name();

    /** Its version, such as {@code 1.0.0}. */
    String version();
}
