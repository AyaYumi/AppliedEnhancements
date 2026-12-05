package com.appliedenhancements.storage;

import appeng.api.config.FuzzyMode;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jetbrains.annotations.Nullable;

/** One index per active storage service. Published buckets are never mutated by a later refresh. */
public final class PlanningInventoryIndex {
    public interface Source {
        @Nullable Snapshot aelis$planningSnapshot(KeyCounter cached);
    }

    // All variants of one primary must stay together for AE2's native fuzzy lookup.
    private static final int BUCKET_COUNT = 64;
    private final KeyCounter[] buckets = new KeyCounter[BUCKET_COUNT];
    private final Set<AEKey> sentinels = new HashSet<>();
    private Snapshot published;
    private boolean changed;

    public PlanningInventoryIndex(KeyCounter cached) {
        for (var entry : cached) update(entry.getKey(), entry.getLongValue());
    }

    private static int bucket(AEKey key) {
        return System.identityHashCode(key.getPrimaryKey()) & (BUCKET_COUNT - 1);
    }

    public void update(AEKey key, long amount) {
        int index = bucket(key);
        var values = buckets[index];
        long before = values == null ? 0 : values.get(key);
        if (before == Math.max(0L, amount)) return;
        if (values == null || (published != null && published.buckets[index] == values)) {
            var writable = new KeyCounter();
            if (values != null) writable.addAll(values);
            buckets[index] = values = writable;
        }
        if (amount > 0) values.set(key, amount);
        else values.remove(key);
        if (amount == Long.MAX_VALUE) sentinels.add(key);
        else if (before == Long.MAX_VALUE) sentinels.remove(key);
        changed = true;
    }

    public Snapshot snapshot() {
        if (published == null || changed) {
            published = new Snapshot(buckets.clone(), Set.copyOf(sentinels));
            changed = false;
        }
        return published;
    }

    public static final class Snapshot {
        private final KeyCounter[] buckets;
        private final Set<AEKey> sentinels;

        private Snapshot(KeyCounter[] buckets, Set<AEKey> sentinels) {
            this.buckets = buckets;
            this.sentinels = sentinels;
        }

        public long amount(AEKey key) {
            var values = buckets[bucket(key)];
            return values == null ? 0 : values.get(key);
        }

        public Collection<Object2LongMap.Entry<AEKey>> variants(AEKey key) {
            var values = buckets[bucket(key)];
            return values == null ? List.of() : values.findFuzzy(key, FuzzyMode.IGNORE_ALL);
        }

        public Set<AEKey> sentinels() {
            return sentinels;
        }
    }
}
