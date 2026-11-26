package sh.pustka.quench.api;

import sh.pustka.quench.api.block.QBlock;
import sh.pustka.quench.api.item.QItem;
import sh.pustka.quench.impl.adapter.TagAdapter;

/**
 * A tag: a named group of blocks or items that data packs fill, such as {@code minecraft:logs}.
 * Make one once, in a static field, and test blocks and items against it with their {@code is}.
 *
 * @param <T> what the tag groups: {@link QBlock} or {@link QItem}
 */
public interface QTag<T> {
    /** The tag's id, such as {@code minecraft:logs}. */
    default QId id() {
        return TagAdapter.id(this);
    }

    /** The block tag with this id. Its contents come from data packs, so it can be made before they load. */
    static QTag<QBlock> block(String id) {
        return TagAdapter.block(QId.parse(id));
    }

    /** The item tag with this id. */
    static QTag<QItem> item(String id) {
        return TagAdapter.item(QId.parse(id));
    }
}
