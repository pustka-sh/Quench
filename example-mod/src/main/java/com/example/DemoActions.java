package com.example;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import sh.pustka.quench.api.block.QBlock;
import sh.pustka.quench.api.client.QClient;
import sh.pustka.quench.api.block.QProperty;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.world.QDirection;
import sh.pustka.quench.api.world.QPos;
import sh.pustka.quench.api.world.QServerWorld;
import sh.pustka.quench.api.world.QWorld;

/**
 * What {@code -Dexamplemod.demo=events} does that the API can't yet: using a block as a player's
 * right-click would, and reading the creative menu's tabs. These use Minecraft's own classes; Quench's
 * API objects are Minecraft's, so they cast straight to them.
 */
public final class DemoActions {
    /** The ruby block, while its tooltip shows over the HUD for the demo's screenshot; {@code HudTooltipDemoMixin} draws it. */
    public static volatile ItemStack rubyTooltip;

    private DemoActions() {
    }

    static void showRubyTooltip(boolean show) {
        rubyTooltip = show ? new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse("examplemod:ruby_block"))) : null;
    }

    /** Runs {@code /quench profile 3} on the player's server, as an operator would; its report goes to the server's log. */
    static void profile(QPlayer player) {
        MinecraftServer server = ((ServerPlayer) player).level().getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "quench profile 3");
    }

    /** Places a ruby lamp beside the player and uses it as their right-click would, which runs its RubyLamp behavior. */
    static void useLamp(QPlayer player, QServerWorld world) {
        QPos pos = player.blockPos().relative(QDirection.WEST, 2);
        world.setBlockState(pos, QBlock.of("examplemod:ruby_lamp").defaultState());
        QProperty<?> lit = QProperty.of(world.blockState(pos).block(), "lit").orElseThrow();
        Object before = world.blockState(pos).get(lit);
        BlockPos blockPos = (BlockPos) pos;
        ((BlockState) world.blockState(pos)).useWithoutItem((Level) world, (Player) player,
                new BlockHitResult(Vec3.atCenterOf(blockPos), Direction.UP, blockPos, false));
        ExampleMod.LOGGER.info("Demo: {} used a ruby lamp: lit was {}, now {}, giving off light {}", player.name(), before,
                world.blockState(pos).get(lit), world.blockState(pos).lightEmission());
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
        List<String> components = new ArrayList<>();
        for (Component line : ruby.getTooltipLines(Item.TooltipContext.of(minecraft.level), minecraft.player, TooltipFlag.NORMAL)) {
            ClientTooltipComponent component = ClientTooltipComponent.create(line.getVisualOrderText());
            components.add(component.getClass().getSimpleName() + " " + component.getWidth(minecraft.font) + "x" + component.getHeight(minecraft.font));
        }
        ExampleMod.LOGGER.info("Demo: Minecraft draws it as {}", components);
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
