package sh.pustka.quench.impl.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import org.junit.jupiter.api.Test;

import sh.pustka.quench.api.client.TooltipImage;

/** An image line goes through a tooltip as a line, and comes out as its own component. */
class TooltipImagesTest {
    @Test
    void anImageLineBecomesItsImageWhenMinecraftMakesTheComponents() {
        TooltipImage image = (canvas, x, y) -> {};
        Component line = TooltipImages.line(40, 20, image);

        // As Minecraft does for each line: its visual order text, then a component for it
        ClientTooltipComponent component = TooltipImages.component(line.getVisualOrderText());

        assertInstanceOf(TooltipImages.ImageComponent.class, component);
        assertEquals(40, component.getWidth(null));
        assertEquals(20, component.getHeight(null));
        assertEquals("", line.getString(), "anything reading the tooltip's text finds none here");
    }

    @Test
    void textIsLeftToMinecraft() {
        assertNull(TooltipImages.component(FormattedCharSequence.forward("text", Style.EMPTY)));
    }
}
