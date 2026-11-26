package sh.pustka.quench.api.block;

import java.util.List;
import java.util.Optional;

import sh.pustka.quench.impl.adapter.PropertyAdapter;

/**
 * One of the values a block's states vary by, such as a lamp's {@code lit} or stairs' {@code facing}.
 * Yes-or-no properties hold {@link Boolean}s and numbered ones {@link Integer}s. The rest, such as
 * {@code facing}, hold their values' names as Strings: {@code "north"}, {@code "up"}.
 *
 * @param <T> the type of its values
 */
public interface QProperty<T> {
    /** Its name, such as {@code lit}. */
    String name();

    /** Every value it can take, in order. */
    List<T> values();

    /**
     * One of the block's own properties, by name. Properties belong to the blocks made with them, so
     * read or change a block's states with the one this returns.
     */
    static Optional<QProperty<?>> of(QBlock block, String name) {
        return PropertyAdapter.of(block, name);
    }

    /**
     * A new yes-or-no property, for a mod's own block. Make each one once, in a static field, and
     * give it to the block as it's made.
     */
    static QProperty<Boolean> bool(String name) {
        return PropertyAdapter.bool(name);
    }

    /** A new property numbered from {@code min} to {@code max}, for a mod's own block. */
    static QProperty<Integer> integer(String name, int min, int max) {
        return PropertyAdapter.integer(name, min, max);
    }
}
