package sh.pustka.quench.impl.adapter;

import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.QTag;
import sh.pustka.quench.api.block.QBlock;
import sh.pustka.quench.api.item.QItem;

/** Tags are Minecraft's {@code TagKey}s, which it already makes one of per id. */
public final class TagAdapter {
    private TagAdapter() {
    }

    @SuppressWarnings("unchecked")
    static TagKey<Block> blockTag(QTag<QBlock> tag) {
        return (TagKey<Block>) (Object) tag;
    }

    @SuppressWarnings("unchecked")
    static TagKey<Item> itemTag(QTag<QItem> tag) {
        return (TagKey<Item>) (Object) tag;
    }

    public static QId id(QTag<?> tag) {
        return IdAdapter.api(((TagKey<?>) (Object) tag).location());
    }

    @SuppressWarnings("unchecked")
    public static QTag<QBlock> block(QId id) {
        return (QTag<QBlock>) (Object) TagKey.create(Registries.BLOCK, IdAdapter.vanilla(id));
    }

    @SuppressWarnings("unchecked")
    public static QTag<QItem> item(QId id) {
        return (QTag<QItem>) (Object) TagKey.create(Registries.ITEM, IdAdapter.vanilla(id));
    }
}
