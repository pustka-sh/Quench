package sh.pustka.quench.impl.adapter;

import net.minecraft.IdentifierException;
import net.minecraft.resources.Identifier;

import sh.pustka.quench.api.QId;

/**
 * The 26.3 adapter's ids: a {@link QId} is Minecraft's {@code Identifier}, which Quench's patches
 * make implement it. Like the rest of this package, it's the only code that changes when Minecraft
 * does; the API in {@code sh.pustka.quench.api} stays as it is.
 */
public final class IdAdapter {
    private IdAdapter() {
    }

    static Identifier vanilla(QId id) {
        return (Identifier) (Object) id;
    }

    static QId api(Identifier id) {
        return (QId) (Object) id;
    }

    public static String namespace(QId id) {
        return vanilla(id).getNamespace();
    }

    public static String path(QId id) {
        return vanilla(id).getPath();
    }

    public static QId of(String namespace, String path) {
        try {
            return api(Identifier.fromNamespaceAndPath(namespace, path));
        } catch (IdentifierException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        }
    }

    public static QId parse(String id) {
        try {
            return api(Identifier.parse(id));
        } catch (IdentifierException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        }
    }
}
