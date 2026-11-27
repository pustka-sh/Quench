package sh.pustka.quench.impl.client;

import java.util.List;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentContents;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.contents.PlainTextContents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.FormattedCharSink;

import sh.pustka.quench.api.client.TooltipImage;

/**
 * Mods' images in tooltips. A tooltip is a list of lines until Minecraft draws it, so an image goes
 * in as a line with no text, which stands for itself when Minecraft turns lines into the components
 * it draws: Quench's patch to {@code ClientTooltipComponent.create} gives back the image's own.
 */
public final class TooltipImages {
    private static final HudCanvasImpl CANVAS = new HudCanvasImpl();

    private TooltipImages() {
    }

    /** A tooltip line that's the image. */
    public static Component line(int width, int height, TooltipImage image) {
        return new ImageLine(new ImageComponent(width, height, image));
    }

    /** Called at the start of the patched {@code ClientTooltipComponent.create}: an image line's component, or null for a line of text. */
    public static ClientTooltipComponent component(FormattedCharSequence line) {
        return line instanceof ImageLine image ? image.component : null;
    }

    /** No text, no style and no siblings, so anything that reads a tooltip's text finds nothing here. */
    private static final class ImageLine implements Component, FormattedCharSequence {
        private final ImageComponent component;

        ImageLine(ImageComponent component) {
            this.component = component;
        }

        @Override
        public Style getStyle() {
            return Style.EMPTY;
        }

        @Override
        public ComponentContents getContents() {
            return PlainTextContents.EMPTY;
        }

        @Override
        public List<Component> getSiblings() {
            return List.of();
        }

        @Override
        public FormattedCharSequence getVisualOrderText() {
            return this;
        }

        @Override
        public boolean accept(FormattedCharSink sink) {
            return true;
        }
    }

    record ImageComponent(int width, int height, TooltipImage image) implements ClientTooltipComponent {
        @Override
        public int getHeight(Font font) {
            return height;
        }

        @Override
        public int getWidth(Font font) {
            return width;
        }

        @Override
        public void extractImage(Font font, int x, int y, int w, int h, GuiGraphicsExtractor graphics) {
            CANVAS.use(graphics);
            try {
                image.draw(CANVAS, x, y);
            } finally {
                CANVAS.use(null);
            }
        }
    }
}
