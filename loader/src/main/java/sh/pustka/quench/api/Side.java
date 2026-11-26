package sh.pustka.quench.api;

/**
 * Which game Quench is running. The client also runs singleplayer's built-in server, so server-side
 * events fire on both; only a dedicated server is {@link #SERVER}.
 */
public enum Side {
    CLIENT,
    SERVER
}
