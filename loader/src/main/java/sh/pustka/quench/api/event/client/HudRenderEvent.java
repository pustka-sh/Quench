package sh.pustka.quench.api.event.client;

import sh.pustka.quench.api.client.HudCanvas;
import sh.pustka.quench.api.client.QClient;
import sh.pustka.quench.api.event.Event;

/**
 * Each frame the HUD is drawn, after Minecraft's own HUD: draw on it with {@link #canvas()}. It
 * doesn't fire while the HUD is hidden with F1, or while a world is loading.
 */
public interface HudRenderEvent extends Event {
    QClient client();

    HudCanvas canvas();

    /** How far the frame is between two ticks, 0 to 1, for moving things smoothly. */
    float partialTick();
}
