package sh.pustka.quench.api.event;

/**
 * Something Quench tells listeners about. Listen to the exact event: {@code ServerTickEvent.End},
 * not {@code ServerTickEvent}.
 *
 * <p>Quench reuses each event's object, so firing one allocates nothing. Don't keep an event after
 * the listener returns: copy what you need out of it instead.
 */
public interface Event {
}
