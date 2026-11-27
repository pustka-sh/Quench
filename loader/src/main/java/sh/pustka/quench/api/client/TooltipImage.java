package sh.pustka.quench.api.client;

/**
 * An image in an item's tooltip, from {@code ItemTooltipEvent.addImage}: it draws the area the
 * tooltip made room for, each frame the tooltip shows.
 */
@FunctionalInterface
public interface TooltipImage {
    /** Draws the image with its top left corner at (x, y). */
    void draw(HudCanvas canvas, int x, int y);
}
