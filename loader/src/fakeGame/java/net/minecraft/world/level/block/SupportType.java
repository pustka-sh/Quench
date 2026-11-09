package net.minecraft.world.level.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Like vanilla's: the center and rigid checks join the block's support shape with their own. */
public enum SupportType {
    FULL {
        @Override
        public boolean isSupporting(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
            return true;
        }
    },
    CENTER {
        @Override
        public boolean isSupporting(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
            return !Shapes.joinIsNotEmpty(state.getBlockSupportShape(level, pos), Holder.CENTER, BooleanOp.ONLY_SECOND);
        }
    },
    RIGID {
        @Override
        public boolean isSupporting(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
            return !Shapes.joinIsNotEmpty(state.getBlockSupportShape(level, pos), Holder.RIGID, BooleanOp.ONLY_SECOND);
        }
    };

    public abstract boolean isSupporting(BlockState state, BlockGetter level, BlockPos pos, Direction direction);

    private static final class Holder {
        static final VoxelShape CENTER = new VoxelShape();
        static final VoxelShape RIGID = new VoxelShape();
    }
}
