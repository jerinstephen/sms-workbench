package app.smsworkbench;

import java.lang.ref.WeakReference;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Thread-safe, in-memory bounded LRU cache for background-prepared screen view-models.
 * Never persisted to disk; cleared immediately when PIN lock engages or on PIN-locked backgrounding.
 */
final class PreparedCache<K, V> {
    record Key(String screen, YearMonth month, boolean demo, long revision, ZoneId zone) {
        Key {
            screen = screen == null ? "" : screen;
        }

        boolean sameScope(Key other) {
            return other != null
                && Objects.equals(screen, other.screen)
                && Objects.equals(month, other.month)
                && demo == other.demo
                && Objects.equals(zone, other.zone);
        }

        String groupId() {
            return screen + "|" + demo + "|" + (zone == null ? "" : zone.getId());
        }
    }

    private static final java.util.concurrent.atomic.AtomicLong CLEAR_EPOCH = new java.util.concurrent.atomic.AtomicLong();

    static long clearEpoch() { return CLEAR_EPOCH.get(); }

    private static final Object DEFAULT_GROUP = new Object();
    private static final List<WeakReference<PreparedCache<?, ?>>> INSTANCES = new ArrayList<>();

    private final Object lock = new Object();
    private final int maxPerGroup;
    private final Function<K, Object> groupExtractor;
    private final LinkedHashMap<K, V> entries = new LinkedHashMap<>(16, 0.75f, true);

    PreparedCache() {
        this(3);
    }

    PreparedCache(int maxPerGroup) {
        this(maxPerGroup, key -> key instanceof Key k ? k.groupId() : DEFAULT_GROUP);
    }

    PreparedCache(int maxPerGroup, Function<K, Object> groupExtractor) {
        if (maxPerGroup < 1) throw new IllegalArgumentException("maxPerGroup must be >= 1");
        this.maxPerGroup = maxPerGroup;
        this.groupExtractor = Objects.requireNonNull(groupExtractor, "groupExtractor");
        register(this);
    }

    private static void register(PreparedCache<?, ?> cache) {
        synchronized (INSTANCES) {
            INSTANCES.removeIf(ref -> ref.get() == null);
            INSTANCES.add(new WeakReference<>(cache));
        }
    }

    static void clearAll() {
        CLEAR_EPOCH.incrementAndGet();
        List<PreparedCache<?, ?>> live = new ArrayList<>();
        synchronized (INSTANCES) {
            var it = INSTANCES.iterator();
            while (it.hasNext()) {
                PreparedCache<?, ?> c = it.next().get();
                if (c == null) it.remove();
                else live.add(c);
            }
        }
        for (PreparedCache<?, ?> cache : live) {
            cache.clear();
        }
    }

    V get(K key) {
        if (key == null) return null;
        synchronized (lock) {
            return entries.get(key);
        }
    }

    V latestMatching(Predicate<K> predicate) {
        if (predicate == null) return null;
        synchronized (lock) {
            V matched = null;
            for (Map.Entry<K, V> e : entries.entrySet()) {
                if (predicate.test(e.getKey())) {
                    matched = e.getValue();
                }
            }
            return matched;
        }
    }

    K latestKeyMatching(Predicate<K> predicate) {
        if (predicate == null) return null;
        synchronized (lock) {
            K matched = null;
            for (K k : entries.keySet()) {
                if (predicate.test(k)) {
                    matched = k;
                }
            }
            return matched;
        }
    }

    boolean putIfCurrentEpoch(K key, V value, long expectedEpoch) {
        synchronized (INSTANCES) {
            if (CLEAR_EPOCH.get() != expectedEpoch) return false;
            put(key, value);
            return true;
        }
    }

    void put(K key, V value) {
        if (key == null) return;
        synchronized (lock) {
            if (value == null) {
                entries.remove(key);
                return;
            }
            if (key instanceof Key incoming) {
                entries.keySet().removeIf(k -> k instanceof Key existing && incoming.sameScope(existing) && !incoming.equals(existing));
            }
            entries.put(key, value);
            Object group = groupExtractor.apply(key);
            int groupCount = 0;
            for (K k : entries.keySet()) {
                if (Objects.equals(groupExtractor.apply(k), group)) groupCount++;
            }
            if (groupCount > maxPerGroup) {
                var it = entries.entrySet().iterator();
                while (it.hasNext() && groupCount > maxPerGroup) {
                    K eldestKey = it.next().getKey();
                    if (Objects.equals(groupExtractor.apply(eldestKey), group) && !eldestKey.equals(key)) {
                        it.remove();
                        groupCount--;
                    }
                }
            }
        }
    }

    int removeIf(Predicate<K> predicate) {
        if (predicate == null) return 0;
        synchronized (lock) {
            int removed = 0;
            var it = entries.entrySet().iterator();
            while (it.hasNext()) {
                if (predicate.test(it.next().getKey())) {
                    it.remove();
                    removed++;
                }
            }
            return removed;
        }
    }

    int removeEntriesIf(java.util.function.BiPredicate<K, V> predicate) {
        if (predicate == null) return 0;
        synchronized (lock) {
            int removed = 0;
            var it = entries.entrySet().iterator();
            while (it.hasNext()) {
                var e = it.next();
                if (predicate.test(e.getKey(), e.getValue())) {
                    it.remove();
                    removed++;
                }
            }
            return removed;
        }
    }

    void clear() {
        synchronized (lock) {
            entries.clear();
        }
    }

    int size() {
        synchronized (lock) {
            return entries.size();
        }
    }

    List<K> keysSnapshot() {
        synchronized (lock) {
            return new ArrayList<>(entries.keySet());
        }
    }
}
