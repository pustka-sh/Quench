package sh.pustka.quench.impl.event;

/** A mod's listener threw; the message names the mod and the listener, and crash reports blame the mod. */
public final class ListenerException extends RuntimeException {
    private final String modId;

    public ListenerException(String modId, String message, Throwable cause) {
        super(message, cause);
        this.modId = modId;
    }

    public String modId() {
        return modId;
    }
}
