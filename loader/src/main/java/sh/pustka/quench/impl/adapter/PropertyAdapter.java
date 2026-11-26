package sh.pustka.quench.impl.adapter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.Property;

import sh.pustka.quench.api.block.QBlock;
import sh.pustka.quench.api.block.QProperty;

/**
 * Properties are the one API type that isn't Minecraft's own object: a {@link QProperty} is a view of
 * Minecraft's {@code Property}, so values whose types are Minecraft's, such as its {@code Direction},
 * can be shown by name. Each property has one view, so views compare with {@code ==} too.
 */
public final class PropertyAdapter {
    private static final Map<Property<?>, View<?>> VIEWS = new ConcurrentHashMap<>();

    private PropertyAdapter() {
    }

    /**
     * One of Minecraft's properties as the API shows it: booleans and integers as they are, every
     * other kind by its values' names.
     *
     * @param <T> the type the API shows its values as
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static final class View<T> implements QProperty<T> {
        private final Property vanilla;
        private final boolean byName;
        private final List<T> values;

        private View(Property<?> vanilla) {
            this.vanilla = vanilla;
            this.byName = !(vanilla instanceof BooleanProperty) && !(vanilla instanceof IntegerProperty);
            List<T> values = new ArrayList<>();
            for (Object value : vanilla.getPossibleValues()) {
                values.add(byName ? (T) this.vanilla.getName((Comparable) value) : (T) value);
            }
            this.values = List.copyOf(values);
        }

        Property<?> vanilla() {
            return vanilla;
        }

        @Override
        public String name() {
            return vanilla.getName();
        }

        @Override
        public List<T> values() {
            return values;
        }

        T get(BlockState state) {
            Comparable value = state.getValue(vanilla);
            return byName ? (T) vanilla.getName(value) : (T) value;
        }

        BlockState with(BlockState state, T value) {
            Comparable vanillaValue;
            if (byName) {
                Optional<?> named = vanilla.getValue((String) value);
                if (named.isEmpty()) {
                    throw new IllegalArgumentException(name() + " has no value " + value + "; it takes " + values);
                }
                vanillaValue = (Comparable) named.get();
            } else {
                vanillaValue = (Comparable) value;
            }
            return state.setValue(vanilla, vanillaValue);
        }

        BlockState cycle(BlockState state) {
            return state.cycle(vanilla);
        }

        @Override
        public String toString() {
            return name() + values;
        }
    }

    @SuppressWarnings("unchecked")
    static <T> View<T> view(QProperty<T> property) {
        return (View<T>) property;
    }

    static View<?> view(Property<?> property) {
        return VIEWS.computeIfAbsent(property, View::new);
    }

    public static Optional<QProperty<?>> of(QBlock block, String name) {
        return Optional.ofNullable(BlockAdapter.vanilla(block).getStateDefinition().getProperty(name)).map(PropertyAdapter::view);
    }

    @SuppressWarnings("unchecked")
    public static QProperty<Boolean> bool(String name) {
        return (QProperty<Boolean>) view(BooleanProperty.create(name));
    }

    @SuppressWarnings("unchecked")
    public static QProperty<Integer> integer(String name, int min, int max) {
        return (QProperty<Integer>) view(IntegerProperty.create(name, min, max));
    }
}
