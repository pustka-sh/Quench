package sh.pustka.quench.impl.content;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Where mods' items go in the creative menu's tabs, as their content files say. */
public final class CreativeTabs {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    private static final Map<Identifier, List<Placement>> BY_TAB = new ConcurrentHashMap<>();
    private static final Set<Identifier> WARNED = ConcurrentHashMap.newKeySet();

    /** @param after the item it follows, or null for the end of the tab */
    private record Placement(Item item, Identifier after) {
    }

    private CreativeTabs() {
    }

    static void place(Identifier tab, Identifier after, Item item) {
        BY_TAB.computeIfAbsent(tab, t -> new CopyOnWriteArrayList<>()).add(new Placement(item, after));
    }

    /**
     * At the end of {@code CreativeModeTab.buildContents}, with the tab's freshly built contents:
     * puts mods' items in, in the order their content files list them. An item to follow that isn't
     * in the tab puts it at the end, with a warning, once.
     */
    public static void built(CreativeModeTab tab, Collection<ItemStack> items, Set<ItemStack> search) {
        Identifier id = BuiltInRegistries.CREATIVE_MODE_TAB.getKey(tab);
        List<Placement> placements = id == null ? null : BY_TAB.get(id);
        if (placements == null) {
            return;
        }
        List<ItemStack> tabItems = new ArrayList<>(items);
        List<ItemStack> searchItems = new ArrayList<>(search);
        Map<Identifier, ItemStack> lastInTab = new java.util.HashMap<>();
        Map<Identifier, ItemStack> lastInSearch = new java.util.HashMap<>();
        for (Placement placement : placements) {
            ItemStack stack = new ItemStack(placement.item());
            insert(tabItems, stack, placement, lastInTab, id);
            insert(searchItems, stack.copy(), placement, lastInSearch, null);
        }
        items.clear();
        items.addAll(tabItems);
        search.clear();
        search.addAll(searchItems);
    }

    /**
     * Puts the stack after the item it follows, and after any mod item put there before it, so items
     * that follow the same one keep their content files' order.
     */
    private static void insert(List<ItemStack> list, ItemStack stack, Placement placement, Map<Identifier, ItemStack> last, Identifier warnFor) {
        int at = list.size();
        if (placement.after() != null) {
            ItemStack previous = last.get(placement.after());
            boolean found = previous != null;
            if (found) {
                // Stacks compare by identity, so this finds the one put in earlier
                at = list.indexOf(previous) + 1;
            } else {
                for (int i = list.size() - 1; i >= 0 && !found; i--) {
                    if (BuiltInRegistries.ITEM.getKey(list.get(i).getItem()).equals(placement.after())) {
                        at = i + 1;
                        found = true;
                    }
                }
            }
            if (!found && warnFor != null && WARNED.add(placement.after())) {
                LOGGER.warn("{} goes after {} in the creative tab {}, which doesn't have it; it's at the end instead",
                        BuiltInRegistries.ITEM.getKey(placement.item()), placement.after(), warnFor);
            }
            last.put(placement.after(), stack);
        }
        list.add(at, stack);
    }
}
