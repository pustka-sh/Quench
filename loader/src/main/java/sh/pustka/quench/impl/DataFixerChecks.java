package sh.pustka.quench.impl;

import com.mojang.datafixers.DSL;
import com.mojang.datafixers.types.Type;
import net.minecraft.util.Util;

/**
 * Called from the patched registrations of entity types and block entity types, which look each
 * one up in vanilla's data fixer schema and drop the result: the lookup only logs an error for a
 * type the schema doesn't know.
 *
 * <ul>
 *   <li>Mods' entity types: the schema only knows vanilla's types, so for each mod's entity
 *       type, Quench's placeholder included, Minecraft would log "No data fixer registered" as an
 *       error on every launch. Mods' types have no data fixers to find, so the lookup is skipped.
 *   <li>Vanilla's own types, while Quench hasn't built the data fixer: they're always in vanilla's
 *       schema, and looking them up would build the whole fixer at startup; see {@link LazyDataFixers}.
 * </ul>
 */
public final class DataFixerChecks {
    private DataFixerChecks() {
    }

    /** Stands in for {@code Util.fetchChoiceType} in {@code EntityType.Builder.build}, which gets namespaced names. */
    public static Type<?> fetchChoiceType(DSL.TypeReference reference, String name) {
        return name.startsWith("minecraft:") ? fetchVanillaChoiceType(reference, name) : null;
    }

    /** Stands in for {@code Util.fetchChoiceType} in {@code BlockEntityTypes}, which only checks vanilla's own types. */
    public static Type<?> fetchVanillaChoiceType(DSL.TypeReference reference, String name) {
        return LazyDataFixers.deferred() ? null : Util.fetchChoiceType(reference, name);
    }
}
