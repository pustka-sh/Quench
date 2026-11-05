package sh.pustka.quench.impl.anneal;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/**
 * Remembers what a {@link PlaceholderBlock} replaced: the original block state, and the original
 * block entity's data if it had one, such as a modded chest's items. Both are kept exactly as
 * they were saved, and {@link ChunkPlaceholders} puts them back when the block exists again.
 */
public final class PlaceholderBlockEntity extends BlockEntity {
    static BlockEntityType<PlaceholderBlockEntity> type;

    private CompoundTag originalState;
    private CompoundTag originalBlockEntity;

    public PlaceholderBlockEntity(BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    /** The block state this placeholder replaced, as {@code {id, properties}}. */
    public CompoundTag originalState() {
        return originalState;
    }

    /** The replaced block's block entity data, or null if it had none. */
    public CompoundTag originalBlockEntity() {
        return originalBlockEntity;
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        originalState = input.read(ChunkPlaceholders.ORIGINAL_STATE, CompoundTag.CODEC).orElse(null);
        originalBlockEntity = input.read(ChunkPlaceholders.ORIGINAL_BLOCK_ENTITY, CompoundTag.CODEC).orElse(null);
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (originalState != null) {
            output.store(ChunkPlaceholders.ORIGINAL_STATE, CompoundTag.CODEC, originalState);
        }
        if (originalBlockEntity != null) {
            output.store(ChunkPlaceholders.ORIGINAL_BLOCK_ENTITY, CompoundTag.CODEC, originalBlockEntity);
        }
    }
}
