package sh.pustka.quench.installer;

import java.io.IOException;

/** A problem the player can fix, with a message that says how; shown without a stack trace. */
final class InstallException extends IOException {
    private static final long serialVersionUID = 1L;

    InstallException(String message) {
        super(message);
    }

    InstallException(String message, Throwable cause) {
        super(message, cause);
    }
}
