package sh.pustka.quench.impl;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

import sh.pustka.quench.impl.anneal.Anneal;
import sh.pustka.quench.impl.anneal.LeftoversCommand;

/**
 * Quench's own commands, under {@code /quench}. For now that's {@code /quench leftovers}, which
 * needs Anneal, so without it there's no {@code /quench} at all.
 */
public final class QuenchCommands {
    private QuenchCommands() {
    }

    /** Called by the patched {@code Commands} constructor, once vanilla's commands are in. */
    public static void register(Commands commands, Commands.CommandSelection selection, CommandBuildContext context) {
        if (!Anneal.active()) {
            return;
        }
        // Like /fill or /kill, it changes the world, so it takes the same permission
        LiteralArgumentBuilder<CommandSourceStack> quench = Commands.literal("quench")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS));
        LeftoversCommand.register(quench);
        commands.getDispatcher().register(quench);
    }
}
