package net.minecraft.world.level.block.state;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.shapes.VoxelShape;

public class BlockState {
    private final VoxelShape supportShape;

    public BlockState(VoxelShape supportShape) {
        this.supportShape = supportShape;
    }

    public VoxelShape getBlockSupportShape(BlockGetter level, BlockPos pos) {
        return supportShape;
    }
}
