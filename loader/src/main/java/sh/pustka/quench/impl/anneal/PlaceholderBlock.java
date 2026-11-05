package sh.pustka.quench.impl.anneal;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Stands in for a block whose mod was removed. It can't be broken or pushed and drops nothing, so
 * the original comes back intact if the mod returns. Its block entity holds what was there.
 *
 * <p>It has no model yet, so it shows Minecraft's missing-texture cube, which at least marks it.
 */
public final class PlaceholderBlock extends Block implements EntityBlock {

    public PlaceholderBlock(Properties properties) {
        super(properties);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new PlaceholderBlockEntity(pos, state);
    }
}
