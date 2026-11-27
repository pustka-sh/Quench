package sh.pustka.rubies;

import sh.pustka.quench.api.block.QBlockState;
import sh.pustka.quench.api.block.QProperty;
import sh.pustka.quench.api.content.BlockBehavior;
import sh.pustka.quench.api.content.UseResult;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.world.QPos;
import sh.pustka.quench.api.world.QServerWorld;
import sh.pustka.quench.api.world.QWorld;

/**
 * The ruby lamp: right-clicking it turns it on or off, so it lights a room without redstone. Its
 * content file gives it the {@code lit} property, and light 15 while lit.
 */
public final class RubyLamp implements BlockBehavior {
    private QProperty<?> lit;

    @Override
    public UseResult use(QPlayer player, QWorld world, QPos pos, QBlockState state) {
        if (lit == null) {
            lit = QProperty.of(state.block(), "lit").orElseThrow();
        }
        if (world instanceof QServerWorld server) {
            server.setBlockState(pos, state.cycle(lit));
        }
        return UseResult.SUCCESS;
    }
}
