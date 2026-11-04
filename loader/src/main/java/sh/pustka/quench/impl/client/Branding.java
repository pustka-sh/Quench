package sh.pustka.quench.impl.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import sh.pustka.quench.impl.Mods;

/** Called from patched vanilla code to show Quench in the window title and on the title screen. */
public final class Branding {
    private static final String NAME = "Quench " + System.getProperty("quench.version", "dev");

    private Branding() {
    }

    /** Wraps the version in the window title: "Minecraft* 26.3 (Quench 0.1.0)". */
    public static String windowTitleVersion(String version) {
        return version + " (" + NAME + ")";
    }

    /** Draws vanilla's version line, then "Quench 0.1.0 (2 mods)" above it in the same fading color. */
    public static void titleScreenVersion(GuiGraphicsExtractor graphics, Font font, String text, int x, int y, int color) {
        graphics.text(font, text, x, y, color);
        int count = Mods.all().size();
        String line = count == 0 ? NAME : NAME + " (" + count + (count == 1 ? " mod)" : " mods)");
        graphics.text(font, line, x, y - font.lineHeight - 1, color);
    }
}
