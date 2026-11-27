package sh.pustka.quench.api.item;

import java.util.Optional;

import sh.pustka.quench.api.QTag;
import sh.pustka.quench.api.entity.QLivingEntity;
import sh.pustka.quench.impl.adapter.ItemStackAdapter;

/**
 * Some number of one item, as held in a hand or a slot, with its own damage, name and other
 * details. Stacks change in place: the one in a player's hand is the one in their inventory. An
 * empty stack is the item air with a count of 0.
 */
public interface QItemStack {
    default QItem item() {
        return ItemStackAdapter.item(this);
    }

    default int count() {
        return ItemStackAdapter.count(this);
    }

    /** Sets how many there are; 0 or less leaves the stack empty. */
    default void setCount(int count) {
        ItemStackAdapter.setCount(this, count);
    }

    default boolean isEmpty() {
        return ItemStackAdapter.isEmpty(this);
    }

    default boolean is(QItem item) {
        return ItemStackAdapter.item(this) == item;
    }

    default boolean is(QTag<QItem> tag) {
        return ItemStackAdapter.is(this, tag);
    }

    /** Whether it wears out with use, like a tool. */
    default boolean isDamageable() {
        return ItemStackAdapter.isDamageable(this);
    }

    /** How worn it is: 0 for new, up to {@link #maxDamage()}. */
    default int damage() {
        return ItemStackAdapter.damage(this);
    }

    default int maxDamage() {
        return ItemStackAdapter.maxDamage(this);
    }

    /**
     * Wears it down as using it would, Unbreaking included, breaking it once it's fully worn.
     * Nothing happens to players in creative mode. Only on the server.
     *
     * @param holder who holds it, in either hand; it breaks in their hand with the sound and particles
     */
    default void damage(int amount, QLivingEntity holder) {
        ItemStackAdapter.hurt(this, amount, holder);
    }

    /** What eating it does, for food; empty for anything that can't be eaten. */
    default Optional<QFood> food() {
        return ItemStackAdapter.food(this);
    }

    /** A separate stack with the same item, count and details. */
    default QItemStack copy() {
        return ItemStackAdapter.copy(this);
    }

    /**
     * A new stack of this many.
     *
     * @throws IllegalStateException during main entrypoints: Minecraft only gives items their
     *                               details as its registries freeze, just after them
     */
    static QItemStack of(QItem item, int count) {
        return ItemStackAdapter.of(item, count);
    }

    /** The empty stack: no item. */
    static QItemStack empty() {
        return ItemStackAdapter.empty();
    }
}
