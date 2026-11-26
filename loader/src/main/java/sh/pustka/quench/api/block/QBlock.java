package sh.pustka.quench.api.block;

import java.util.Optional;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.QTag;
import sh.pustka.quench.api.item.QItem;
import sh.pustka.quench.impl.adapter.BlockAdapter;

/**
 * A kind of block, such as stone. Each kind exists once, so compare blocks with {@code ==}. What's
 * placed in the world is one of its {@link QBlockState}s.
 */
public interface QBlock {
    /** Its id, such as {@code minecraft:stone}. */
    default QId id() {
        return BlockAdapter.id(this);
    }

    /** The state it's placed in unless something says otherwise. */
    default QBlockState defaultState() {
        return BlockAdapter.defaultState(this);
    }

    /** The item that places it, or air's item if it has none, as with fire. */
    default QItem item() {
        return BlockAdapter.item(this);
    }

    /** Whether the block is in the tag, as data packs have filled it. */
    default boolean is(QTag<QBlock> tag) {
        return BlockAdapter.is(this, tag);
    }

    /** How long it takes to break: stone is 1.5, obsidian 50, and -1 means it can't be broken, like bedrock. */
    default float hardness() {
        return BlockAdapter.hardness(this);
    }

    /** How well it stands up to explosions: stone is 6, obsidian 1,200. */
    default float blastResistance() {
        return BlockAdapter.blastResistance(this);
    }

    /**
     * The block with this id. Make it once, in a static field, after Minecraft's own blocks exist:
     * from an entrypoint, an event, or anything they run.
     *
     * @throws IllegalArgumentException if no block has that id
     */
    static QBlock of(String id) {
        return find(id).orElseThrow(() -> new IllegalArgumentException("No block has the id " + id));
    }

    /** The block with this id, if there's one. */
    static Optional<QBlock> find(String id) {
        return BlockAdapter.find(QId.parse(id));
    }
}
