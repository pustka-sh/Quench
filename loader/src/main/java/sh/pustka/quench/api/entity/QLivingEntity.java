package sh.pustka.quench.api.entity;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.item.QItemStack;
import sh.pustka.quench.impl.adapter.EntityAdapter;

/** An entity with health that can hold things and die: mobs, animals and players. */
public interface QLivingEntity extends QEntity {
    /** Its health: each heart on the bar is 2. */
    default float health() {
        return EntityAdapter.health(this);
    }

    default float maxHealth() {
        return EntityAdapter.maxHealth(this);
    }

    /** Extra health from absorption, shown as golden hearts. */
    default float absorption() {
        return EntityAdapter.absorption(this);
    }

    /** Whether it has the effect now, such as {@code minecraft:regeneration}; false for an effect there isn't. */
    default boolean hasEffect(QId effect) {
        return EntityAdapter.hasEffect(this, effect);
    }

    /** What's in its main hand, or an empty stack. Changing the stack changes what it holds. */
    default QItemStack mainHandItem() {
        return EntityAdapter.mainHandItem(this);
    }

    default QItemStack offHandItem() {
        return EntityAdapter.offHandItem(this);
    }

    /** Puts the stack in its hand, in place of what was there; an empty stack leaves the hand empty. */
    default void setItemInHand(QHand hand, QItemStack stack) {
        EntityAdapter.setItemInHand(this, hand, stack);
    }
}
