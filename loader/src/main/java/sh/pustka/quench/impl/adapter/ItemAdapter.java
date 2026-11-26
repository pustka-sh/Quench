package sh.pustka.quench.impl.adapter;

import java.util.Optional;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.QTag;
import sh.pustka.quench.api.item.QItem;
import sh.pustka.quench.api.item.QItemStack;

/** Items are Minecraft's {@code Item}s. */
public final class ItemAdapter {
    private ItemAdapter() {
    }

    static Item vanilla(QItem item) {
        return (Item) (Object) item;
    }

    static QItem api(Item item) {
        return (QItem) (Object) item;
    }

    public static QId id(QItem item) {
        return IdAdapter.api(vanilla(item).builtInRegistryHolder().key().identifier());
    }

    public static QItemStack defaultStack(QItem item) {
        return ItemStackAdapter.api(requireComponents(vanilla(item)).getDefaultInstance());
    }

    public static int maxStackSize(QItem item) {
        return requireComponents(vanilla(item)).getDefaultMaxStackSize();
    }

    /**
     * Minecraft gives items their details, such as stack size and damage, as its registries freeze,
     * after every mod's main entrypoint. Before that, stacks can't be made; say so instead of
     * Minecraft's "Components not bound yet".
     */
    static Item requireComponents(Item item) {
        if (!item.builtInRegistryHolder().areComponentsBound()) {
            throw new IllegalStateException("Item details aren't ready until Minecraft's registries are complete, after every mod's "
                    + "main entrypoint; make item stacks from an event, or a client or server entrypoint");
        }
        return item;
    }

    public static boolean is(QItem item, QTag<QItem> tag) {
        return vanilla(item).builtInRegistryHolder().is(TagAdapter.itemTag(tag));
    }

    public static Optional<QItem> find(QId id) {
        return BuiltInRegistries.ITEM.get(IdAdapter.vanilla(id)).map(holder -> api(holder.value()));
    }
}
