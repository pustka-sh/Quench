package sh.pustka.quench.api.client;

import java.util.function.Consumer;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.item.QItemStack;

/**
 * Draws on the screen, in the GUI's scaled pixels: (0, 0) is the top left, and {@link #width()} by
 * {@link #height()} the whole screen at the player's GUI scale. The HUD's events and tooltip
 * images draw through one. Colors are ARGB, such as {@code 0xFFFFFFFF} for opaque white and
 * {@code 0x80000000} for half-transparent black; for sprites and textures, a color tints them, so
 * white leaves them as they are and its alpha makes them see-through.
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

    /** A sprite tinted with the color, such as {@code 0x80FFFFFF} for half see-through. */
    void sprite(QId sprite, int x, int y, int width, int height, int color);

    /**
     * Part of a sprite, as Minecraft draws a bar that fills up: the sprite at
     * {@code spriteWidth} by {@code spriteHeight}, of which only the {@code width} by {@code height}
     * pixels from ({@code u}, {@code v}) show, at (x, y).
     */
    void spritePart(QId sprite, int spriteWidth, int spriteHeight, int u, int v, int x, int y, int width, int height, int color);

    /**
     * Part of a texture that isn't in the GUI's atlas, such as a sheet of icons a mod ships as one
     * image: {@code mymod:textures/icons.png} is that file in the mod's assets. The {@code width}
     * by {@code height} pixels from ({@code u}, {@code v}) of a texture {@code textureWidth} by
     * {@code textureHeight} in size are drawn at (x, y).
     */
    void texture(QId texture, int x, int y, int u, int v, int width, int height, int textureWidth, int textureHeight, int color);

    /**
     * Draws at another scale, such as smaller text: inside, (0, 0) is at (x, y), and everything
     * drawn is scaled by the factor. {@link #width()} and {@link #height()} stay the screen's.
     */
    void scaled(float scale, int x, int y, Consumer<HudCanvas> drawing);
}
