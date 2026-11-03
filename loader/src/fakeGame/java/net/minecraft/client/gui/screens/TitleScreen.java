package net.minecraft.client.gui.screens;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

public class TitleScreen {
    private final Font font = new Font();
    private final int height = 240;

    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.text(font, "Minecraft 1.0-test", 2, height - 10, 0x80FFFFFF);
    }
}
