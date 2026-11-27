package com.example;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;

import sh.pustka.quench.api.client.QClient;
import sh.pustka.quench.api.world.QWorld;

/**
 * What the demos do on the client that the API can't yet: showing a tooltip, reading the creative
 * menu's tabs and taking screenshots. These use Minecraft's own classes; Quench's API objects are
 * Minecraft's, so they cast straight to them. The server's are in {@link ServerDemoActions}, since
 * a dedicated server can't load this class.
 */
public final class DemoActions {
    /** An item whose tooltip shows over the HUD for a demo's screenshot, or null; {@code HudTooltipDemoMixin} draws it. */
    public static volatile ItemStack tooltipShown;

    private DemoActions() {
    }

    static void showRubyTooltip(boolean show) {
        tooltipShown = show ? new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse("examplemod:ruby_block"))) : null;
    }

    /** Shows the tooltip of what the player holds over the HUD, or stops showing it. */
    static void showHeldTooltip(QClient client, boolean show) {
        Player player = ((Minecraft) client).player;
        tooltipShown = show && player != null ? player.getMainHandItem().copy() : null;
    }

    /**
     * What the held item's tooltip is drawn as, the same item's when it hides its tooltip, and a
     * screenshot, as F2 takes, of the HUD with the tooltip over it.
     */
    static void checkFood(QClient client) {
        Minecraft minecraft = (Minecraft) client;
        ItemStack held = minecraft.player.getMainHandItem();
        ItemStack hidden = held.copy();
        hidden.set(DataComponents.TOOLTIP_DISPLAY, new TooltipDisplay(true, TooltipDisplay.DEFAULT.hiddenComponents()));
        ExampleMod.LOGGER.info("Demo: the {} in hand has a tooltip Minecraft draws as {}, or {} when it hides its tooltip; the client sees food {}, "
                + "saturation {}, health {}", BuiltInRegistries.ITEM.getKey(held.getItem()), tooltipComponents(minecraft, held),
                tooltipComponents(minecraft, hidden), minecraft.player.getFoodData().getFoodLevel(), minecraft.player.getFoodData().getSaturationLevel(),
                minecraft.player.getHealth());
        Screenshot.grab(minecraft, false);
    }

    /** As Minecraft makes the components it draws for an item's tooltip: text lines, and mods' images. */
    private static List<String> tooltipComponents(Minecraft minecraft, ItemStack stack) {
        List<String> components = new ArrayList<>();
        for (Component line : stack.getTooltipLines(Item.TooltipContext.of(minecraft.level), minecraft.player, TooltipFlag.NORMAL)) {
            ClientTooltipComponent component = ClientTooltipComponent.create(line.getVisualOrderText());
            components.add(component.getClass().getSimpleName() + " " + component.getWidth(minecraft.font) + "x" + component.getHeight(minecraft.font));
        }
        return components;
    }

    /**
     * Three seconds into a world: the ruby block's tooltip as Minecraft builds it, the key binding
     * among Minecraft's in Controls, and a screenshot, as F2 takes, of the HUD line and the overlay.
     */
    static void checkRendering(QClient client) {
        Minecraft minecraft = (Minecraft) client;
        ItemStack ruby = new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse("examplemod:ruby_block")));
        List<String> lines = new ArrayList<>();
        for (Component line : ruby.getTooltipLines(Item.TooltipContext.of(minecraft.level), minecraft.player, TooltipFlag.NORMAL)) {
            lines.add(line.getString());
        }
        ExampleMod.LOGGER.info("Demo: the ruby block's tooltip reads {}", lines);
        // As Minecraft makes the components it draws: text lines, and Example Mod's image
        ExampleMod.LOGGER.info("Demo: Minecraft draws it as {}", tooltipComponents(minecraft, ruby));
        boolean listed = Arrays.stream(minecraft.options.keyMappings).anyMatch(mapping -> mapping.getName().equals("key.examplemod.toggle_hud"));
        ExampleMod.LOGGER.info("Demo: the HUD key binding is {} Minecraft's key bindings", listed ? "among" : "missing from");
        Screenshot.grab(minecraft, false);
        // Then the player dies on the server, as /kill would, to see the death event for players
        IntegratedServer server = minecraft.getSingleplayerServer();
        if (server != null && minecraft.player != null) {
            UUID id = minecraft.player.getUUID();
            server.execute(() -> {
                ServerPlayer player = server.getPlayerList().getPlayer(id);
                if (player != null) {
                    player.kill(player.level());
                }
            });
        }
    }

    /** Builds the creative menu's tabs, as opening it would, and shows where the example mod's items went. */
    static void creativeTabs(QWorld world) {
        Level level = (Level) world;
        CreativeModeTabs.tryRebuildTabContents(level.enabledFeatures(), true, level.registryAccess());
        for (String[] place : new String[][] {{"building_blocks", "examplemod:ruby_block"}, {"redstone_blocks", "examplemod:ruby_lamp"}}) {
            CreativeModeTab tab = BuiltInRegistries.CREATIVE_MODE_TAB.getValue(Identifier.withDefaultNamespace(place[0]));
            List<String> items = new ArrayList<>();
            for (ItemStack stack : tab.getDisplayItems()) {
                items.add(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
            }
            int at = items.indexOf(place[1]);
            ExampleMod.LOGGER.info("Demo: in the creative tab {}, {} is item {} of {}, after {}", place[0], place[1], at + 1, items.size(),
                    at > 0 ? items.get(at - 1) : "nothing");
        }
    }
}
