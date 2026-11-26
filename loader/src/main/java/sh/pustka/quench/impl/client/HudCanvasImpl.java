package sh.pustka.quench.impl.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.client.HudCanvas;
import sh.pustka.quench.api.item.QItemStack;

/**
 * The HUD canvas over Minecraft's {@code GuiGraphicsExtractor}, which 26.3 draws the GUI through.
 * One of these is reused, pointed at each frame's graphics while the HUD event fires.
 */
public final class HudCanvasImpl implements HudCanvas {
    private GuiGraphicsExtractor graphics;

    public void use(GuiGraphicsExtractor graphics) {
        this.graphics = graphics;
    }

    private GuiGraphicsExtractor graphics() {
        if (graphics == null) {
            throw new IllegalStateException("The HUD canvas is only for drawing while HudRenderEvent fires");
        }
        return graphics;
    }

    @Override
    public int width() {
        return graphics().guiWidth();
    }

    @Override
    public int height() {
        return graphics().guiHeight();
    }

    @Override
    public void text(String text, int x, int y, int color) {
        graphics().text(Minecraft.getInstance().font, text, x, y, color);
    }

    @Override
    public void text(String text, int x, int y, int color, boolean shadow) {
        graphics().text(Minecraft.getInstance().font, text, x, y, color, shadow);
    }

    @Override
    public int textWidth(String text) {
        return Minecraft.getInstance().font.width(text);
    }

    @Override
    public int lineHeight() {
        return Minecraft.getInstance().font.lineHeight;
    }

    @Override
    public void fill(int x0, int y0, int x1, int y1, int color) {
        graphics().fill(x0, y0, x1, y1, color);
    }

    @Override
    public void item(QItemStack stack, int x, int y) {
        graphics().item((ItemStack) (Object) stack, x, y);
    }

    @Override
    public void sprite(QId sprite, int x, int y, int width, int height) {
        graphics().blitSprite(RenderPipelines.GUI_TEXTURED, (Identifier) (Object) sprite, x, y, width, height);
    }
}
