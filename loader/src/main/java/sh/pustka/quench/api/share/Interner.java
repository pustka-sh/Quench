package sh.pustka.quench.api.share;

/**
 * Keeps one copy of each distinct value: {@link #intern} returns the copy it already has of an equal
 * value, or keeps the one it's given. Values must be immutable, with {@code equals} and
 * {@code hashCode} that compare what they hold, like records. Safe to use from any thread.
 *
 * @param <T> what it holds
 */
public interface Interner<T> {
    /** The one copy of a value equal to this one: an earlier one, or this one if it's the first. */
    T intern(T value);

    /** How many distinct values it holds now. */
    int size();

    /** How many calls to {@link #intern} were given a copy of a value it already had, and returned that one instead. */
    long duplicates();
}
