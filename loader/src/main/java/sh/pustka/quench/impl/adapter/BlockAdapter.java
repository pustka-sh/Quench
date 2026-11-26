package sh.pustka.quench.impl.adapter;

import java.util.Optional;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.QTag;
import sh.pustka.quench.api.block.QBlock;
import sh.pustka.quench.api.block.QBlockState;
import sh.pustka.quench.api.item.QItem;

/** Blocks are Minecraft's {@code Block}s. */
public final class BlockAdapter {
    private BlockAdapter() {
    }

    static Block vanilla(QBlock block) {
        return (Block) (Object) block;
    }

    static QBlock api(Block block) {
        return (QBlock) (Object) block;
    }

    /** From the block's own registry entry, a field away, rather than a lookup in the registry. */
    public static QId id(QBlock block) {
        return IdAdapter.api(vanilla(block).builtInRegistryHolder().key().identifier());
    }

    public static QBlockState defaultState(QBlock block) {
        return BlockStateAdapter.api(vanilla(block).defaultBlockState());
    }

    public static QItem item(QBlock block) {
        return ItemAdapter.api(vanilla(block).asItem());
    }

    public static boolean is(QBlock block, QTag<QBlock> tag) {
        return vanilla(block).builtInRegistryHolder().is(TagAdapter.blockTag(tag));
    }

    public static float hardness(QBlock block) {
        return vanilla(block).defaultDestroyTime();
    }

    public static float blastResistance(QBlock block) {
        return vanilla(block).getExplosionResistance();
    }

    /** By the registry's holders, which unlike its values don't fall back to air for an unknown id. */
    public static Optional<QBlock> find(QId id) {
        return BuiltInRegistries.BLOCK.get(IdAdapter.vanilla(id)).map(holder -> api(holder.value()));
    }
}
