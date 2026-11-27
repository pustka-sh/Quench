package sh.pustka.quench.impl.profile;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

/** {@code /quench profile [seconds]}: runs the tick profiler for 10 seconds, or as many as given, up to 300. */
public final class ProfileCommand {
    private ProfileCommand() {
    }

    public static void register(LiteralArgumentBuilder<CommandSourceStack> quench) {
        quench.then(Commands.literal("profile")
                .executes(context -> start(context.getSource(), 10))
                .then(Commands.argument("seconds", IntegerArgumentType.integer(1, 300))
                        .executes(context -> start(context.getSource(), IntegerArgumentType.getInteger(context, "seconds")))));
    }

    private static int start(CommandSourceStack source, int seconds) {
        String problem = Profiler.start(source.getServer(), seconds, line -> source.sendSuccess(() -> Component.literal(line), false));
        if (problem != null) {
            source.sendFailure(Component.literal(problem));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Profiling every mod for " + seconds + " s..."), false);
        return 1;
    }
}
