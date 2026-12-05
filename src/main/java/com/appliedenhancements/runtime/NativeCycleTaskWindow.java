package com.appliedenhancements.runtime;

import appeng.api.crafting.IPatternDetails;
import appeng.api.stacks.AEKey;
import com.appliedenhancements.api.AelisCycleRuntimeController;
import com.appliedenhancements.mixin.ExecutingCraftingJobCycleAccessor;
import com.appliedenhancements.mixin.ExecutingCraftingTaskProgressAccessor;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.jetbrains.annotations.Nullable;

/**
 * Exposes one eligible task to executors that use AE2's native task map and remaining-craft counter.
 * They must respect that counter and debit accepted crafts (or remove an exhausted entry). Work a
 * batcher starts without honoring or updating AE2's task progress cannot be accounted for here.
 */
public final class NativeCycleTaskWindow {
    // Failed probes resume at the next entry on the next pass. In particular, a stalled CPU must not
    // walk thousands of ordinary tasks every tick, nor let blocked cycle variants starve prerequisites.
    private static final int MAX_PROBES_PER_QUEUE = 64;

    private final ExecutingCraftingJobCycleAccessor job;
    private final AelisCycleRuntimeController runtime;
    private final Map<IPatternDetails, ExecutingCraftingTaskProgressAccessor> full;
    private final Map<IPatternDetails, ExecutingCraftingTaskProgressAccessor> projected = new Object2ObjectOpenHashMap<>(1);
    private final LinkedHashSet<IPatternDetails> all = new LinkedHashSet<>();
    private final LinkedHashSet<IPatternDetails> prerequisites = new LinkedHashSet<>();
    private final Map<AEKey, LinkedHashSet<IPatternDetails>> cyclePatterns = new HashMap<>();
    private ExecutingCraftingTaskProgressAccessor detached;
    private Attempt active;

    @SuppressWarnings("unchecked") // AE2's package-private TaskProgress implements our accessor after transformation.
    public NativeCycleTaskWindow(ExecutingCraftingJobCycleAccessor job, AelisCycleRuntimeController runtime) {
        this.job = job;
        this.runtime = runtime;
        this.full = (Map<IPatternDetails, ExecutingCraftingTaskProgressAccessor>) job.appliedenhancements$getTasks();
        var phase = runtime.plan().phase();
        for (var it = full.entrySet().iterator(); it.hasNext();) {
            var task = it.next();
            if (task.getValue().appliedenhancements$getValue() <= 0) {
                it.remove(); // Same cleanup as AE2's task loop, performed once on load.
                continue;
            }
            var pattern = task.getKey();
            var definition = pattern.getDefinition();
            all.add(pattern);
            if (runtime.isCyclePattern(definition)) {
                cyclePatterns.computeIfAbsent(definition, ignored -> new LinkedHashSet<>(1)).add(pattern);
            } else if (phase == null || phase.prerequisitePatterns().contains(definition)) {
                prerequisites.add(pattern);
            }
        }
    }

    /** Take a fresh pass after a successful push: the active step or return barrier may have changed. */
    public Candidates candidates() {
        if (active != null) throw new IllegalStateException("Already executing a native task");
        if (runtime.isCyclePhaseComplete()) return new Candidates(null, all);
        var step = runtime.currentStep().orElse(null);
        return new Candidates(step == null ? null : cyclePatterns.get(step.patternDefinition()), prerequisites);
    }

    public static final class Candidates {
        private final LinkedHashSet<IPatternDetails> preferred;
        private final LinkedHashSet<IPatternDetails> others;
        private int preferredLeft;
        private int othersLeft;

        private Candidates(LinkedHashSet<IPatternDetails> preferred, LinkedHashSet<IPatternDetails> others) {
            this.preferred = preferred;
            this.others = others;
            preferredLeft = preferred == null ? 0 : Math.min(preferred.size(), MAX_PROBES_PER_QUEUE);
            othersLeft = Math.min(others.size(), MAX_PROBES_PER_QUEUE);
        }

        /** Returns each candidate at most once per pass; interrupted passes resume fairly. */
        public @Nullable IPatternDetails next() {
            if (preferredLeft > 0 && !preferred.isEmpty()) {
                preferredLeft--;
                return rotate(preferred);
            }
            if (othersLeft > 0 && !others.isEmpty()) {
                othersLeft--;
                return rotate(others);
            }
            return null;
        }

        private static IPatternDetails rotate(LinkedHashSet<IPatternDetails> queue) {
            var iterator = queue.iterator();
            var first = iterator.next();
            iterator.remove();
            queue.add(first);
            return first;
        }
    }

    /** A zero limit (or a now-ineligible candidate) exposes no task, never the unguarded native map. */
    public Attempt open(IPatternDetails pattern, long maximumCrafts) {
        if (active != null) throw new IllegalStateException("Already executing a native task");
        if (maximumCrafts < 0) throw new IllegalArgumentException("Negative task limit");
        var progress = full.get(pattern);
        long total = progress == null ? 0 : progress.appliedenhancements$getValue();
        var definition = pattern.getDefinition();
        long quota = Math.min(total, maximumCrafts);
        if (total <= 0) {
            if (progress != null) full.remove(pattern);
            forget(pattern, definition);
            quota = 0;
        } else if (!runtime.canDispatch(definition, Set.of())) {
            quota = 0;
        } else {
            var step = runtime.currentStep().orElse(null);
            if (step != null && step.patternDefinition().equals(definition)) {
                quota = Math.min(quota, runtime.remainingCrafts());
            }
        }
        if (quota > 0) {
            if (detached == null) detached = newProgress(progress);
            detached.appliedenhancements$setValue(quota);
            projected.put(pattern, detached);
        }
        var attempt = new Attempt(pattern, definition, progress, total, quota);
        job.appliedenhancements$setTasks(projected);
        active = attempt;
        return attempt;
    }

    private static ExecutingCraftingTaskProgressAccessor newProgress(ExecutingCraftingTaskProgressAccessor sample) {
        // The native task loop CHECKCASTs its value to AE2's package-private TaskProgress. Construct one
        // real instance per job, not a wrapper and not the real counter temporarily overwritten with a quota.
        try {
            var constructor = sample.getClass().getDeclaredConstructor();
            constructor.setAccessible(true);
            return (ExecutingCraftingTaskProgressAccessor) constructor.newInstance();
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot create native crafting task progress", failure);
        }
    }

    private void forget(IPatternDetails pattern, AEKey definition) {
        all.remove(pattern);
        var group = cyclePatterns.get(definition);
        if (group != null) {
            group.remove(pattern);
            if (group.isEmpty()) cyclePatterns.remove(definition);
        } else {
            prerequisites.remove(pattern);
        }
    }

    /** The original native map, including any debit already visible to a reentrant status query or save. */
    public Map<IPatternDetails, ?> fullTasks() {
        if (active != null) active.publishDebit();
        return full;
    }

    /** For native readers that read job.tasks directly, rather than through {@link #fullTasks()}. */
    public void withFullTasks(Runnable reader) {
        var attempt = active;
        if (attempt == null || job.appliedenhancements$getTasks() == full) {
            reader.run();
            return;
        }
        job.appliedenhancements$setTasks(fullTasks());
        try {
            reader.run();
        } finally {
            if (active == attempt) job.appliedenhancements$setTasks(projected);
        }
    }

    public final class Attempt implements AutoCloseable {
        private final IPatternDetails pattern;
        private final AEKey definition;
        private final ExecutingCraftingTaskProgressAccessor progress;
        private final long total;
        private final long quota;
        private long published;
        private long invalidBalance; // Zero is a valid balance, so it cannot describe an out-of-quota write.

        private Attempt(IPatternDetails pattern, AEKey definition, ExecutingCraftingTaskProgressAccessor progress,
                long total, long quota) {
            this.pattern = pattern;
            this.definition = definition;
            this.progress = progress;
            this.total = total;
            this.quota = quota;
        }

        public long quota() {
            return quota;
        }

        /** Native operations need not equal crafts. Never borrow an invalid debit from later steps. */
        public long used() {
            if (invalidBalance != 0) throw invalidDebit();
            if (active != this) return published;
            var entry = projected.get(pattern);
            if (entry == null && quota == 0) return 0;
            // AE2 and cooperative accessors may remove the entry rather than write zero. Check the
            // detached object even after removal: a negative write before removal is still an overrun.
            long left = (entry == null ? detached : entry).appliedenhancements$getValue();
            if (left < 0 || left > quota) {
                invalidBalance = left;
                throw invalidDebit();
            }
            return entry == null ? quota : quota - left;
        }

        private IllegalStateException invalidDebit() {
            return new IllegalStateException("Native crafting executor left " + invalidBalance
                    + " crafts for an exposed quota of " + quota + "; refusing to reconcile the invalid debit");
        }

        private void publishDebit() {
            long used = used();
            if (used == published) return;
            long left = total - used;
            progress.appliedenhancements$setValue(left);
            if (left == 0) full.remove(pattern);
            else if (published == total) full.put(pattern, progress); // A batcher rolled back after a nested read.
            published = used;
        }

        @Override
        public void close() {
            if (active != this) return;
            try {
                publishDebit();
                if (published > 0 && published == total) forget(pattern, definition);
            } finally {
                job.appliedenhancements$setTasks(full);
                active = null;
                projected.clear();
            }
        }
    }
}
