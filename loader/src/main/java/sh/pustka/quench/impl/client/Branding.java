package sh.pustka.quench.impl.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Called from patched vanilla code to show Quench in the window title and on the title screen. */
public final class Branding {
    private static final String NAME = "Quench " + System.getProperty("quench.version", "dev");

    private Branding() {
    }

    /** Wraps the version in the window title: "Minecraft* 26.1.2 (Quench 0.1.0)". */
    public static String windowTitleVersion(String version) {
        return version + " (" + NAME + ")";
    }

    /** Draws vanilla's version line, then a Quench line above it in the same fading color. */
    public static void titleScreenVersion(GuiGraphicsExtractor graphics, Font font, String text, int x, int y, int color) {
        graphics.text(font, text, x, y, color);
        graphics.text(font, NAME, x, y - font.lineHeight - 1, color);
    }
}
