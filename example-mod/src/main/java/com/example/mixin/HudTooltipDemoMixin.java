package com.example.mixin;

import java.util.List;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.gui.screens.inventory.tooltip.DefaultTooltipPositioner;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.example.DemoActions;

/**
 * For the demos: draws an item's tooltip over the HUD for a moment, so a demo's screenshot has a
 * tooltip with mods' images in it without an item being hovered: the ruby block's, with Example
 * Mod's image, or the held food's, with AppleSkin's. Quench's API has no way to show a tooltip, so
 * this goes through Minecraft's own.
 */
@Mixin(Hud.class)
abstract class HudTooltipDemoMixin {
    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void examplemod$showDemoTooltip(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo info) {
        ItemStack shown = DemoActions.tooltipShown;
        if (shown == null) {
            return;
        }
        // The lines as setTooltipForNextFrame makes them, but drawn now: only screens draw what's set for the next frame
        Minecraft minecraft = Minecraft.getInstance();
        List<ClientTooltipComponent> lines = Screen.getTooltipFromItem(minecraft, shown).stream()
                .map(line -> ClientTooltipComponent.create(line.getVisualOrderText()))
                .toList();
        graphics.tooltip(minecraft.font, lines, graphics.guiWidth() / 2 + 20, 60, DefaultTooltipPositioner.INSTANCE, null, true);
    }
}
