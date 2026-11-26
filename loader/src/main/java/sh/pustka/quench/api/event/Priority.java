package sh.pustka.quench.api.event;

/**
 * When a listener runs among an event's others: {@link #EARLIEST} first. Cancel early, so later
 * listeners can see it; react late, to see what the others did.
 */
public enum Priority {
    EARLIEST,
    EARLY,
    NORMAL,
    LATE,
    LATEST
}
