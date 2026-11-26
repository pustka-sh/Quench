package sh.pustka.quench.api.item;

import java.util.Optional;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.QTag;
import sh.pustka.quench.impl.adapter.ItemAdapter;

/** A kind of item, such as a diamond. Each kind exists once, so compare items with {@code ==}; what players hold is a {@link QItemStack}. */
public interface QItem {
    /** Its id, such as {@code minecraft:diamond}. */
    default QId id() {
        return ItemAdapter.id(this);
    }

    /**
     * A stack of one, as the creative menu gives it. Like {@link #maxStackSize()}, it needs the item's
     * details, which Minecraft gives items as its registries freeze, just after every mod's main
     * entrypoint; until then it throws {@link IllegalStateException}.
     */
    default QItemStack defaultStack() {
        return ItemAdapter.defaultStack(this);
    }

    /** How many fit in one stack unless a stack says otherwise: 64 for most, 1 for tools. Not during main entrypoints. */
    default int maxStackSize() {
        return ItemAdapter.maxStackSize(this);
    }

    default boolean is(QTag<QItem> tag) {
        return ItemAdapter.is(this, tag);
    }

    /**
     * The item with this id. Make it once, in a static field, after Minecraft's own items exist.
     *
     * @throws IllegalArgumentException if no item has that id
     */
    static QItem of(String id) {
        return find(id).orElseThrow(() -> new IllegalArgumentException("No item has the id " + id));
    }

    static Optional<QItem> find(String id) {
        return ItemAdapter.find(QId.parse(id));
    }
}
