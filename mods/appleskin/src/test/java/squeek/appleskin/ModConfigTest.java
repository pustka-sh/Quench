package squeek.appleskin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ModConfigTest {
    @Test
    void readsTheFileJanksonWritesOnFabric() {
        // As upstream's Jankson writes it, block comments and all
        String text = """
                {
                	/* If true, shows the hunger and saturation values of food in its tooltip while holding SHIFT
                	*/
                	"showFoodValuesInTooltip": false,
                	/* Alpha value of the flashing icons at their most visible point (1.0 = fully opaque, 0.0 = fully transparent)
                	*/
                	"maxHudOverlayFlashAlpha": 0.4,
                	"showVanillaAnimationsOverlay": false
                }
                """;
        ModConfig config = ModConfig.read(text);
        assertFalse(config.showFoodValuesInTooltip);
        assertFalse(config.showVanillaAnimationsOverlay);
        assertEquals(0.4f, config.maxHudOverlayFlashAlpha);
        // Left out, so as before
        assertTrue(config.showFoodValuesInTooltipAlways);
        assertTrue(config.showFoodExhaustionHudUnderlay);
    }

    @Test
    void whatItWritesReadsBackTheSame() {
        ModConfig config = new ModConfig();
        config.showSaturationHudOverlay = false;
        config.showFoodValuesHudOverlayWhenOffhand = false;
        config.maxHudOverlayFlashAlpha = 0.9f;
        String text = config.write();
        assertTrue(text.startsWith("{\n\t// If true, shows the hunger and saturation values of food in its tooltip while holding SHIFT\n"
                + "\t\"showFoodValuesInTooltip\": true,\n"), text);
        assertTrue(text.endsWith("\t\"maxHudOverlayFlashAlpha\": 0.9\n}\n"), text);

        ModConfig back = ModConfig.read(text);
        assertEquals(config.write(), back.write());
        assertFalse(back.showSaturationHudOverlay);
        assertFalse(back.showFoodValuesHudOverlayWhenOffhand);
        assertEquals(0.9f, back.maxHudOverlayFlashAlpha);
    }

    @Test
    void valuesThatDontFitKeepTheirDefaults() {
        ModConfig config = ModConfig.read("""
                {
                  // A line comment with "showFoodValuesInTooltip": false in it is still a comment
                  "showFoodValuesInTooltipAlways": 0,
                  "showSaturationHudOverlay": "false",
                  "maxHudOverlayFlashAlpha": NaN,
                  "showFoodHealthHudOverlay": maybe,
                  "aSettingAppleSkinDoesntHave": true,
                  showFoodExhaustionHudUnderlay: false
                }
                """);
        assertTrue(config.showFoodValuesInTooltip);
        assertTrue(config.showFoodValuesInTooltipAlways);
        assertTrue(config.showSaturationHudOverlay);
        assertTrue(config.showFoodHealthHudOverlay);
        assertEquals(0.65f, config.maxHudOverlayFlashAlpha);
        // JSON5 lets names go without quotes
        assertFalse(config.showFoodExhaustionHudUnderlay);
    }
}
