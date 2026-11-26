package sh.pustka.quench.api.share;

import java.util.List;
import java.util.Map;

import sh.pustka.quench.impl.share.Interners;

/**
 * Helpers for sharing one copy of immutable data instead of making thousands: interners for a
 * mod's own values, and canonical copies of lists, maps and strings shared by every mod. Each
 * interner counts toward the mod that made it, so Quench can show who saves what.
 *
 * <pre>{@code
 * private static final Interner<Shape> SHAPES = SharedData.weakInterner();
 * shape = SHAPES.intern(shape);
 * }</pre>
 */
public final class SharedData {
    private SharedData() {
    }

    /**
     * An interner that keeps a value only while something else uses it: one nothing refers to
     * anymore is forgotten, as a garbage collection runs. For values that come and go, such as
     * ones made per chunk or per entity.
     */
    public static <T> Interner<T> weakInterner() {
        return Interners.weak();
    }

    /** An interner that keeps every value for good: for a fixed set of values, such as ones read from config. */
    public static <T> Interner<T> strongInterner() {
        return Interners.strong();
    }

    /**
     * The one shared, unmodifiable copy of a list with these elements, in this order. The elements
     * must be immutable too.
     */
    public static <T> List<T> list(List<? extends T> list) {
        return Interners.list(list);
    }

    /** The one shared, unmodifiable copy of a map with these entries. */
    public static <K, V> Map<K, V> map(Map<? extends K, ? extends V> map) {
        return Interners.map(map);
    }

    /** The one shared copy of a string. */
    public static String string(String string) {
        return Interners.string(string);
    }
}
