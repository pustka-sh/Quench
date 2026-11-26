package sh.pustka.quench.api.client;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.item.QItemStack;

/**
 * Draws on the HUD, in the GUI's scaled pixels: (0, 0) is the top left, and {@link #width()} by
 * {@link #height()} the whole screen at the player's GUI scale. Colors are ARGB, such as
 * {@code 0xFFFFFFFF} for opaque white and {@code 0x80000000} for half-transparent black.
 */
public interface HudCanvas {
    int width();

    int height();

    /** Text with a shadow, as Minecraft's HUD writes it. */
    void text(String text, int x, int y, int color);

    void text(String text, int x, int y, int color, boolean shadow);

    /** How wide the text is, in the same pixels. */
    int textWidth(String text);

    /** The height of a line of text: 9. */
    int lineHeight();

    /** A filled rectangle from (x0, y0) up to (x1, y1). */
    void fill(int x0, int y0, int x1, int y1, int color);

    /** An item as the hotbar shows it, 16 by 16, without its count. */
    void item(QItemStack stack, int x, int y);

    /**
     * A sprite from the GUI's atlas, stretched to the size: {@code minecraft:hud/food_full} is
     * {@code textures/gui/sprites/hud/food_full.png}, and a mod's own come from its assets the same way.
     */
    void sprite(QId sprite, int x, int y, int width, int height);
}
