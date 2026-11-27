package sh.pustka.quench.impl.client;

import java.util.function.Consumer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix3x2fStack;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.client.HudCanvas;
import sh.pustka.quench.api.item.QItemStack;

/**
 * The canvas over Minecraft's {@code GuiGraphicsExtractor}, which 26.3 draws the GUI through. Each
 * user keeps one, pointed at the frame's graphics while its event fires or its image draws.
 */
public final class HudCanvasImpl implements HudCanvas {
    private GuiGraphicsExtractor graphics;

    public void use(GuiGraphicsExtractor graphics) {
        this.graphics = graphics;
    }

    private GuiGraphicsExtractor graphics() {
        if (graphics == null) {
            throw new IllegalStateException("A canvas is only for drawing while its event fires, or its tooltip image draws");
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

    @Override
    public void sprite(QId sprite, int x, int y, int width, int height, int color) {
        graphics().blitSprite(RenderPipelines.GUI_TEXTURED, (Identifier) (Object) sprite, x, y, width, height, color);
    }

    @Override
    public void spritePart(QId sprite, int spriteWidth, int spriteHeight, int u, int v, int x, int y, int width, int height, int color) {
        graphics().blitSprite(RenderPipelines.GUI_TEXTURED, (Identifier) (Object) sprite, spriteWidth, spriteHeight, u, v, x, y, width, height, color);
    }

    @Override
    public void texture(QId texture, int x, int y, int u, int v, int width, int height, int textureWidth, int textureHeight, int color) {
        graphics().blit(RenderPipelines.GUI_TEXTURED, (Identifier) (Object) texture, x, y, u, v, width, height, textureWidth, textureHeight, color);
    }

    @Override
    public void scaled(float scale, int x, int y, Consumer<HudCanvas> drawing) {
        Matrix3x2fStack pose = graphics().pose();
        pose.pushMatrix();
        try {
            pose.translate(x, y);
            pose.scale(scale, scale);
            drawing.accept(this);
        } finally {
            pose.popMatrix();
        }
    }
}
