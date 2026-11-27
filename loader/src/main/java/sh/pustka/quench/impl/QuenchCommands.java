package sh.pustka.quench.impl;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

import sh.pustka.quench.impl.anneal.Anneal;
import sh.pustka.quench.impl.anneal.LeftoversCommand;
import sh.pustka.quench.impl.profile.ProfileCommand;

/**
 * Quench's own commands, under {@code /quench}: {@code /quench profile}, the tick profiler, and,
 * with Anneal on, {@code /quench leftovers}.
 */
public final class QuenchCommands {
    private QuenchCommands() {
    }

    /** Called by the patched {@code Commands} constructor, once vanilla's commands are in. */
    public static void register(Commands commands, Commands.CommandSelection selection, CommandBuildContext context) {
        // Like /fill or /kill: leftovers changes the world, and the profiler costs the server time while it runs
        LiteralArgumentBuilder<CommandSourceStack> quench = Commands.literal("quench")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS));
        if (Anneal.active()) {
            LeftoversCommand.register(quench);
        }
        ProfileCommand.register(quench);
        commands.getDispatcher().register(quench);
    }
}
