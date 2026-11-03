package net.minecraft.client.gui;

import java.util.ArrayList;
import java.util.List;

/** Records text calls as "text@x,y#color" instead of drawing. */
public class GuiGraphicsExtractor {
    public final List<String> drawn = new ArrayList<>();

    public void text(Font font, String text, int x, int y, int color) {
        drawn.add(text + "@" + x + "," + y + "#" + Integer.toHexString(color));
    }
}
