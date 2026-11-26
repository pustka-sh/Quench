package sh.pustka.quench.api;

import sh.pustka.quench.impl.adapter.IdAdapter;

/**
 * A namespaced id, such as {@code minecraft:stone} or {@code examplemod:ruby_block}: how Minecraft
 * names blocks, items, worlds and the rest of its registries. Minecraft's own ids are QIds, so they
 * cost nothing to pass around. Compare them with {@code equals}; {@code toString} gives
 * {@code namespace:path}.
 */
public interface QId {
    /** The part before the colon, such as {@code minecraft}. */
    default String namespace() {
        return IdAdapter.namespace(this);
    }

    /** The part after the colon, such as {@code stone}. */
    default String path() {
        return IdAdapter.path(this);
    }

    /**
     * The id {@code namespace:path}.
     *
     * @throws IllegalArgumentException if either part has characters ids can't: namespaces take
     *                                  {@code a-z 0-9 _ . -}, and paths {@code /} as well
     */
    static QId of(String namespace, String path) {
        return IdAdapter.of(namespace, path);
    }

    /**
     * Reads {@code namespace:path}, or a path alone for the {@code minecraft} namespace.
     *
     * @throws IllegalArgumentException if it isn't a valid id
     */
    static QId parse(String id) {
        return IdAdapter.parse(id);
    }
}
