package com.appliedenhancements.api;

import appeng.api.config.Actionable;
import appeng.api.config.PowerMultiplier;
import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.energy.IEnergySource;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.inv.ICraftingInventory;
import com.appliedenhancements.runtime.NativeCpuReturnReservation;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/** Synchronous CPU dispatch of independent copies of one fixed-input recipe. */
public final class AelisCpuBatchExecutor {
    private AelisCpuBatchExecutor() {}

    @FunctionalInterface
    public interface Delivery {
        /** Own all inputs or none. Call own at transfer, before any post-ownership cleanup. */
        void push(IPatternDetails pattern, KeyCounter[] inputs, long crafts, Runnable own);
    }

    @FunctionalInterface
    public interface Accounting {
        /** Debit the accepted task count, observe waiting-ledger changes, and persist host state. */
        void accepted(long crafts, KeyCounter outputs, KeyCounter remainders);
    }

    /**
     * Dispatches at least two copies, or returns zero without committing work. The host supplies the
     * minimum of its remaining task count, tick budget and provider admission limit. Stock and waiting
     * must be the live CPU ledgers; output callbacks can settle waiting entries during push. The host
     * must prevent nested dispatch on the same CPU until this attempt finishes. No remainders or
     * outputs from this batch can fund its inputs. A zero result allows the host's guarded single path.
     */
    public static long tryDispatch(@Nullable AelisCycleRuntimeController runtime, IPatternDetails pattern,
            ICraftingInventory stock, KeyCounter waiting, Level level, long maximumCrafts,
            IEnergySource energy, Delivery delivery, Accounting accounting) {
        if (maximumCrafts < 2) return 0;
        var context = AelisBatchExecutionContext.acquire(runtime, pattern.getDefinition(), stock);
        var guarded = context.inventory();
        long crafts = Math.min(maximumCrafts, context.maximumCrafts());
        if (guarded == null || crafts < 2) return 0;

        var slots = pattern.getInputs();
        var inputs = new KeyCounter();
        var outputs = new KeyCounter();
        var remainders = new KeyCounter();
        var unitSlots = new KeyCounter[slots.length];
        try {
            for (int i = 0; i < slots.length; i++) {
                var slot = slots[i];
                var possible = slot.getPossibleInputs();
                if (possible.length != 1 || possible[0].amount() <= 0 || slot.getMultiplier() <= 0) return 0;
                var key = possible[0].what();
                if (!slot.isValid(key, level)) return 0;
                long amount = Math.multiplyExact(possible[0].amount(), slot.getMultiplier());
                inputs.set(key, Math.addExact(inputs.get(key), amount));
                var holder = unitSlots[i] = new KeyCounter();
                holder.add(key, amount);
                var remainder = slot.getRemainingKey(key);
                if (remainder != null) {
                    remainders.set(remainder, Math.addExact(remainders.get(remainder), slot.getMultiplier()));
                }
            }
            for (var output : pattern.getOutputs()) {
                if (output.amount() <= 0) return 0;
                var key = output.what();
                outputs.set(key, Math.addExact(outputs.get(key), output.amount()));
            }
            // Check overlap before scaling; a container can also be a pattern output.
            for (var entry : outputs) {
                crafts = Math.min(crafts, returnLimit(waiting.get(entry.getKey()),
                        Math.addExact(entry.getLongValue(), remainders.get(entry.getKey()))));
            }
            for (var entry : remainders) {
                if (outputs.get(entry.getKey()) == 0) {
                    crafts = Math.min(crafts, returnLimit(waiting.get(entry.getKey()), entry.getLongValue()));
                }
            }
        } catch (ArithmeticException overflow) {
            return 0;
        }

        double powerPerCraft = 0;
        for (var entry : inputs) {
            var key = entry.getKey();
            long amount = entry.getLongValue();
            crafts = Math.min(crafts, guarded.extract(key, Long.MAX_VALUE, Actionable.SIMULATE) / amount);
            if (crafts < 2) return 0;
            powerPerCraft += (double) amount / key.getAmountPerOperation();
        }
        if (crafts < 2 || !Double.isFinite(powerPerCraft)) return 0;
        if (powerPerCraft > 0) {
            double required = powerPerCraft * crafts;
            double available = energy.extractAEPower(required, Actionable.SIMULATE, PowerMultiplier.CONFIG);
            if (available < required) crafts = Math.min(crafts, (long) (available / powerPerCraft));
            if (crafts < 2) return 0;
        }

        scale(outputs, crafts);
        scale(remainders, crafts);
        for (var holder : unitSlots) scale(holder, crafts);
        var debited = new KeyCounter();
        var ownership = new Ownership();
        try {
            for (var entry : inputs) {
                var key = entry.getKey();
                long required = entry.getLongValue() * crafts;
                long extracted = guarded.extract(key, required, Actionable.MODULATE);
                if (extracted > 0) debited.add(key, extracted);
                if (extracted != required) return 0;
            }
            var reserved = NativeCpuReturnReservation.reserve(waiting, outputs, remainders);
            if (reserved == null) return 0;
            try {
                AelisBatchExecutionContext.Dispatch dispatch;
                try {
                    dispatch = context.beginDispatch(unitSlots, crafts);
                } catch (IllegalStateException incompatibleCycleInputs) {
                    return 0;
                }
                try (dispatch) {
                    try {
                        delivery.push(pattern, unitSlots, crafts, ownership);
                    } finally {
                        if (ownership.transferred) dispatch.accepted();
                    }
                }
            } finally {
                if (!ownership.transferred) NativeCpuReturnReservation.release(waiting, reserved);
            }
        } finally {
            if (ownership.transferred) {
                try {
                    double power = powerPerCraft * crafts;
                    if (power > 0) energy.extractAEPower(power, Actionable.MODULATE, PowerMultiplier.CONFIG);
                } finally {
                    accounting.accepted(crafts, outputs, remainders);
                }
            } else {
                for (var entry : debited) guarded.insert(entry.getKey(), entry.getLongValue(), Actionable.MODULATE);
            }
        }
        return ownership.transferred ? crafts : 0;
    }

    private static long returnLimit(long waiting, long amount) {
        return waiting < 0 ? 0 : (Long.MAX_VALUE - waiting) / amount;
    }

    private static void scale(KeyCounter counter, long crafts) {
        for (var entry : counter) entry.setValue(entry.getLongValue() * crafts);
    }

    private static final class Ownership implements Runnable {
        private boolean transferred;
        @Override public void run() { transferred = true; }
    }
}
