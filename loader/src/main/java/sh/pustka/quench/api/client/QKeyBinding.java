package sh.pustka.quench.api.client;

import sh.pustka.quench.impl.client.KeyBindings;

/**
 * A key players can rebind in Controls, such as one that toggles a mod's overlay. Its name and its
 * category's are translation keys from the mod's language file: a binding named
 * {@code key.lightoverlay.toggle} in the category {@code lightoverlay:overlays} shows the
 * translations of those, the category's as {@code key.category.lightoverlay.overlays}.
 */
public interface QKeyBinding {
    /** True once for each press since it was last asked; check it every client tick. */
    boolean wasPressed();

    /** Whether the key is held down now. */
    boolean isHeld();

    /**
     * Adds a key binding. Only from a client entrypoint: Minecraft reads the list of bindings, and
     * players' choices for them, as the client starts.
     *
     * @param name       its translation key, such as {@code key.lightoverlay.toggle}
     * @param defaultKey the key it starts on, as a GLFW key code: {@code 296} for F7, {@code 79} for O
     * @param category   the id of the category it's listed under in Controls, such as {@code lightoverlay:overlays}
     * @throws IllegalStateException once the client has started, or on a dedicated server
     */
    static QKeyBinding register(String name, int defaultKey, String category) {
        return KeyBindings.register(name, defaultKey, category);
    }
}
