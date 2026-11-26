package sh.pustka.quench.impl.client;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;

import sh.pustka.quench.api.Side;
import sh.pustka.quench.api.client.QKeyBinding;
import sh.pustka.quench.impl.Mods;

/**
 * Mods' key bindings. Minecraft lists every key binding in an array its {@code Options} makes as
 * the client starts, and reads players' choices for them from options.txt; Quench's patch adds
 * mods' bindings to that array, so they show in Controls and keep what players set.
 */
public final class KeyBindings {
    private static final List<KeyMapping> MODS = new ArrayList<>();
    private static volatile boolean optionsMade;

    private KeyBindings() {
    }

    public static synchronized QKeyBinding register(String name, int defaultKey, String category) {
        if (Mods.side() != Side.CLIENT) {
            throw new IllegalStateException("A dedicated server has no key bindings; register " + name + " from a client entrypoint");
        }
        if (optionsMade) {
            throw new IllegalStateException("Key bindings have to be registered from a client entrypoint, before the client starts; "
                    + name + " came too late");
        }
        KeyMapping mapping = new KeyMapping(name, defaultKey, category(Identifier.parse(category)));
        MODS.add(mapping);
        return new Binding(mapping);
    }

    /** Registers a mod's category once; Minecraft's own, and one registered already, are used as they are. */
    private static KeyMapping.Category category(Identifier id) {
        try {
            return KeyMapping.Category.register(id);
        } catch (IllegalArgumentException alreadyRegistered) {
            return new KeyMapping.Category(id);
        }
    }

    /** From the patch to {@code Options}: vanilla's bindings and then mods', in the order they were registered. */
    public static synchronized KeyMapping[] withMods(KeyMapping[] vanilla) {
        optionsMade = true;
        if (MODS.isEmpty()) {
            return vanilla;
        }
        KeyMapping[] all = new KeyMapping[vanilla.length + MODS.size()];
        System.arraycopy(vanilla, 0, all, 0, vanilla.length);
        for (int i = 0; i < MODS.size(); i++) {
            all[vanilla.length + i] = MODS.get(i);
        }
        return all;
    }

    private record Binding(KeyMapping mapping) implements QKeyBinding {
        @Override
        public boolean wasPressed() {
            return mapping.consumeClick();
        }

        @Override
        public boolean isHeld() {
            return mapping.isDown();
        }
    }
}
