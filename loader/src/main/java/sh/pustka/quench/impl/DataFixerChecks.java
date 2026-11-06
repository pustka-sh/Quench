package sh.pustka.quench.impl;

import com.mojang.datafixers.DSL;
import com.mojang.datafixers.types.Type;
import net.minecraft.util.Util;

/**
 * Called from the patched {@code EntityType.Builder.build}. Building an entity type looks it up in
 * vanilla's data fixer schema, which only knows vanilla's types, so for each mod's entity type,
 * Quench's placeholder included, Minecraft would log "No data fixer registered" as an error on
 * every launch. Mods' types have no data fixers to find, so the lookup is skipped for them.
 */
public final class DataFixerChecks {
    private DataFixerChecks() {
    }

    /** Stands in for {@code Util.fetchChoiceType}, whose result the builder doesn't use. */
    public static Type<?> fetchChoiceType(DSL.TypeReference reference, String name) {
        return name.startsWith("minecraft:") ? Util.fetchChoiceType(reference, name) : null;
    }
}
