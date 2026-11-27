package sh.pustka.quench.api.client;

import sh.pustka.quench.api.world.QPos;

/**
 * Draws lines, boxes and text in the world, in its coordinates. What's drawn in one client tick
 * stays on screen until the next, so draw it again each tick for as long as it should show.
 * Colors are ARGB, such as {@code 0xFFFF0000} for opaque red.
 */
public interface WorldOverlay {
    /** A line 3 pixels wide, as Minecraft draws its own debug lines. */
    void line(double x1, double y1, double z1, double x2, double y2, double z2, int color);

    /** A line the given number of pixels wide. */
    void line(double x1, double y1, double z1, double x2, double y2, double z2, int color, float width);

    /** The edges of a block's cube. */
    void box(QPos pos, int color);

    /** The edges of a box from one corner to the other. */
    void box(double minX, double minY, double minZ, double maxX, double maxY, double maxZ, int color);

    /** Text facing the camera, centered on the point. */
    void text(String text, double x, double y, double z, int color);
}
