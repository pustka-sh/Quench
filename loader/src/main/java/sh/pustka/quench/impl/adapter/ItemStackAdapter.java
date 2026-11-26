package sh.pustka.quench.impl.adapter;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

import sh.pustka.quench.api.QTag;
import sh.pustka.quench.api.entity.QLivingEntity;
import sh.pustka.quench.api.item.QItem;
import sh.pustka.quench.api.item.QItemStack;

/** Item stacks are Minecraft's {@code ItemStack}s. */
public final class ItemStackAdapter {
    private ItemStackAdapter() {
    }

    static ItemStack vanilla(QItemStack stack) {
        return (ItemStack) (Object) stack;
    }

    static QItemStack api(ItemStack stack) {
        return (QItemStack) (Object) stack;
    }

    public static QItem item(QItemStack stack) {
        return ItemAdapter.api(vanilla(stack).getItem());
    }

    public static int count(QItemStack stack) {
        return vanilla(stack).getCount();
    }

    public static void setCount(QItemStack stack, int count) {
        vanilla(stack).setCount(count);
    }

    public static boolean isEmpty(QItemStack stack) {
        return vanilla(stack).isEmpty();
    }

    public static boolean is(QItemStack stack, QTag<QItem> tag) {
        return vanilla(stack).is(TagAdapter.itemTag(tag));
    }

    public static boolean isDamageable(QItemStack stack) {
        return vanilla(stack).isDamageableItem();
    }

    public static int damage(QItemStack stack) {
        return vanilla(stack).getDamageValue();
    }

    public static int maxDamage(QItemStack stack) {
        return vanilla(stack).getMaxDamage();
    }

    /** Minecraft wears an item down by the hand that holds it, so the stack breaks in that hand. */
    public static void hurt(QItemStack stack, int amount, QLivingEntity holder) {
        ItemStack itemStack = vanilla(stack);
        LivingEntity entity = EntityAdapter.vanilla(holder);
        InteractionHand hand = entity.getOffhandItem() == itemStack ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        itemStack.hurtAndBreak(amount, entity, hand);
    }

    public static QItemStack copy(QItemStack stack) {
        return api(vanilla(stack).copy());
    }

    public static QItemStack of(QItem item, int count) {
        return api(new ItemStack(ItemAdapter.requireComponents(ItemAdapter.vanilla(item)), count));
    }

    public static QItemStack empty() {
        return api(ItemStack.EMPTY);
    }
}
