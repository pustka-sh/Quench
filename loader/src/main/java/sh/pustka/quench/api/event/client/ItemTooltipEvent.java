package sh.pustka.quench.api.event.client;

import sh.pustka.quench.api.client.TooltipImage;
import sh.pustka.quench.api.event.Event;
import sh.pustka.quench.api.item.QItemStack;

/**
 * An item's tooltip is being made, on the client: add lines and images to the end of it, in the
 * order they're added. An item that hides its tooltip doesn't fire it, as Minecraft hides the
 * tooltip outside creative mode.
 */
public interface ItemTooltipEvent extends Event {
    QItemStack stack();

    /** Whether advanced tooltips are on, with F3+H, which show ids and durability. */
    boolean advanced();

    /** Adds a gray line, as Minecraft writes most of its own. */
    void add(String line);

    /** Adds a line in an RGB color, such as {@code 0xFFAA00} for gold. */
    void add(String line, int color);

    /**
     * Adds an image the size given, in the GUI's pixels, which the tooltip makes room for: it draws
     * each frame the tooltip shows.
     */
    void addImage(int width, int height, TooltipImage image);
}
