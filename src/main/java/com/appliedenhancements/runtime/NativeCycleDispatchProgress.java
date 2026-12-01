package com.appliedenhancements.runtime;

import appeng.api.config.Actionable;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.crafting.inv.ListCraftingInventory;
import com.appliedenhancements.api.AelisCycleRuntimeController;
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** One native task quota. The task debit, not the number of calls to a provider, is authoritative. */
public final class NativeCycleDispatchProgress {
    private final AelisCycleRuntimeController runtime;
    private final int step;
    private final BigInteger before;
    private ArrayDeque<GenericStack> early;

    public NativeCycleDispatchProgress(AelisCycleRuntimeController runtime, boolean cyclicStep) {
        this.runtime = runtime;
        step = cyclicStep ? runtime.stepIndex() : -1;
        before = runtime.exactRemainingCrafts();
    }

    public void reconcile(long used) {
        if (step < 0) return;
        // Participating providers already published their part of this debit before handing over inputs.
        var reported = runtime.stepIndex() == step ? before.subtract(runtime.exactRemainingCrafts()) : before;
        var missing = BigInteger.valueOf(used).subtract(reported);
        if (missing.signum() < 0) throw new IllegalStateException("Cycle dispatch advanced beyond the native task debit");
        if (missing.signum() > 0) runtime.patternDispatched(runtime.plan().steps().get(step).patternDefinition(), missing);
    }

    /** Only a reentrant save needs a copy. Native task ownership may lag an eager provider hook. */
    public AelisCycleRuntimeController checkpoint(long used) {
        if (step < 0) return runtime;
        var reported = runtime.stepIndex() == step ? before.subtract(runtime.exactRemainingCrafts()) : before;
        if (reported.equals(BigInteger.valueOf(used))) return runtime;
        var pending = new LinkedHashMap<>(runtime.snapshot().exactPendingOutputs());
        var definition = runtime.plan().steps().get(step).patternDefinition();
        if (runtime.plan().phase() != null && reported.signum() > 0) {
            runtime.plan().phase().outputsPerPattern().get(definition).forEach((key, perCraft) ->
                    pending.computeIfPresent(key, (ignored, amount) -> {
                        var previous = amount.subtract(reported.multiply(BigInteger.valueOf(perCraft)));
                        return previous.signum() > 0 ? previous : null;
                    }));
        }
        var saved = AelisCycleRuntimeController.withCyclePhase(runtime.plan(),
                new AelisCycleRuntimeController.State(step, before, pending));
        if (used > 0) saved.patternDispatched(definition, used);
        return saved;
    }

    public void writeEarly(CompoundTag cycle, HolderLookup.Provider registries) {
        if (early == null || early.isEmpty()) return;
        var stacks = new ListTag();
        for (var stack : early) stacks.add(GenericStack.writeTag(registries, stack));
        cycle.put("nativeEarlyReturns", stacks);
    }

    public void readEarly(CompoundTag cycle, HolderLookup.Provider registries) {
        for (var tag : cycle.getList("nativeEarlyReturns", Tag.TAG_COMPOUND)) {
            var stack = GenericStack.readTag(registries, (CompoundTag) tag);
            if (stack == null || stack.amount() <= 0) throw new IllegalArgumentException("Invalid native early return");
            if (early == null) early = new ArrayDeque<>();
            early.addLast(stack);
        }
    }

    /** Take ownership only of a real native obligation. The seed/delivery split needs the committed cursor. */
    public long receive(ListCraftingInventory waiting, AEKey key, long amount, Actionable mode) {
        if (key == null || amount <= 0) return 0;
        long claimed = waiting.extract(key, amount, mode);
        if (claimed > 0 && mode == Actionable.MODULATE) {
            if (early == null) early = new ArrayDeque<>();
            early.addLast(new GenericStack(key, claimed));
        }
        return claimed;
    }

    public interface Insert { long insert(AEKey key, long amount, Actionable mode); }

    public void release(ListCraftingInventory waiting, ListCraftingInventory stock, Insert insert) {
        if (early == null) return;
        while (!early.isEmpty()) {
            var stack = early.removeFirst();
            var key = stack.what();
            long count = stack.amount();
            long accepted = 0;
            if (waiting != null) {
                // Temporarily reuse outstanding slots so waiting + count never overflows. Restore
                // only the borrowed slots; independent postings during the insertion stay intact.
                long borrowed = Math.min(count, waiting.list.get(key));
                waiting.list.add(key, count - borrowed);
                accepted = insert.insert(key, count, Actionable.MODULATE);
                waiting.list.add(key, borrowed);
            }
            // Standalone links return zero for final items. We, not the original provider,
            // now own those items; AE2 flushes them to ME after closing the job.
            if (accepted < count) stock.insert(key, count - accepted, Actionable.MODULATE);
        }
    }
}
