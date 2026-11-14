package net.minecraft;

import net.minecraft.world.level.storage.DataVersion;

public interface WorldVersion {
    String name();

    /** The fake game's data version, past the file fixer's introduction at 4772 like vanilla's. */
    default DataVersion dataVersion() {
        return new DataVersion(5000);
    }
}
