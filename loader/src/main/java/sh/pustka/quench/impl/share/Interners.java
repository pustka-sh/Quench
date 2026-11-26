package sh.pustka.quench.impl.share;

import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

import sh.pustka.quench.api.share.Interner;
import sh.pustka.quench.impl.ModOwners;

/**
 * Quench's interners. A weak one keys its table by weak references with the value's own hash and
 * equality, and clears entries whose values were collected as it's next used, so it never keeps a
 * value alive. Every interner is listed with the mod that made it, for Quench's memory report.
 */
public final class Interners {
    /** Every interner made, with its mod, for the memory report. */
    private static final List<Counted> ALL = Collections.synchronizedList(new ArrayList<>());
    private static final Weak<List<?>> LISTS = new Weak<>("quench");
    private static final Weak<Map<?, ?>> MAPS = new Weak<>("quench");
    private static final Weak<String> STRINGS = new Weak<>("quench");

    private Interners() {
    }

    /** An interner as the memory report shows it: whose it is, how many values it holds, how many copies it saved. */
    public record Report(String mod, String kind, int size, long duplicates) {
    }

    /** What every interner holds now, by mod; Quench's own shared lists, maps and strings count as "quench". */
    public static List<Report> reports() {
        List<Report> reports = new ArrayList<>();
        synchronized (ALL) {
            for (Counted interner : ALL) {
                reports.add(new Report(interner.mod(), interner.kind(), interner.size(), interner.duplicates()));
            }
        }
        return reports;
    }

    public static <T> Interner<T> weak() {
        return new Weak<>(ModOwners.caller());
    }

    public static <T> Interner<T> strong() {
        return new Strong<>(ModOwners.caller());
    }

    @SuppressWarnings("unchecked")
    public static <T> List<T> list(List<? extends T> list) {
        return (List<T>) LISTS.intern(List.copyOf(list));
    }

    @SuppressWarnings("unchecked")
    public static <K, V> Map<K, V> map(Map<? extends K, ? extends V> map) {
        return (Map<K, V>) MAPS.intern(Map.copyOf(map));
    }

    public static String string(String string) {
        return STRINGS.intern(string);
    }

    private interface Counted {
        String mod();

        String kind();

        int size();

        long duplicates();
    }

    private static final class Strong<T> implements Interner<T>, Counted {
        private final String mod;
        private final Map<T, T> values = new ConcurrentHashMap<>();
        private final LongAdder duplicates = new LongAdder();

        Strong(String mod) {
            this.mod = mod == null ? "unknown" : mod;
            ALL.add(this);
        }

        @Override
        public T intern(T value) {
            T kept = values.putIfAbsent(value, value);
            if (kept == null) {
                return value;
            }
            if (kept != value) {
                duplicates.increment();
            }
            return kept;
        }

        @Override
        public int size() {
            return values.size();
        }

        @Override
        public long duplicates() {
            return duplicates.sum();
        }

        @Override
        public String mod() {
            return mod;
        }

        @Override
        public String kind() {
            return "strong";
        }
    }

    private static final class Weak<T> implements Interner<T>, Counted {
        private final String mod;
        private final Map<Key<T>, Key<T>> values = new ConcurrentHashMap<>();
        private final ReferenceQueue<T> collected = new ReferenceQueue<>();
        private final LongAdder duplicates = new LongAdder();

        Weak(String mod) {
            this.mod = mod == null ? "unknown" : mod;
            ALL.add(this);
        }

        @Override
        public T intern(T value) {
            expunge();
            Key<T> key = new Key<>(value, collected);
            while (true) {
                Key<T> kept = values.putIfAbsent(key, key);
                if (kept == null) {
                    return value;
                }
                T existing = kept.get();
                if (existing != null) {
                    if (existing != value) {
                        duplicates.increment();
                    }
                    return existing;
                }
                // Collected between the lookup and now: take its place
                values.remove(kept, kept);
            }
        }

        @SuppressWarnings("unchecked")
        private void expunge() {
            Reference<? extends T> gone;
            while ((gone = collected.poll()) != null) {
                values.remove((Key<T>) gone, (Key<T>) gone);
            }
        }

        @Override
        public int size() {
            expunge();
            return values.size();
        }

        @Override
        public long duplicates() {
            return duplicates.sum();
        }

        @Override
        public String mod() {
            return mod;
        }

        @Override
        public String kind() {
            return "weak";
        }
    }

    /** A weak reference that keeps its value's hash, and equals another holding an equal value. */
    private static final class Key<T> extends WeakReference<T> {
        private final int hash;

        Key(T value, ReferenceQueue<T> queue) {
            super(value, queue);
            this.hash = value.hashCode();
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            if (other == this) {
                return true;
            }
            if (!(other instanceof Key<?> key) || key.hash != hash) {
                return false;
            }
            Object mine = get();
            return mine != null && mine.equals(key.get());
        }
    }
}
