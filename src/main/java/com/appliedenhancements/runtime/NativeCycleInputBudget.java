package com.appliedenhancements.runtime;

import appeng.api.config.Actionable;
import appeng.api.config.FuzzyMode;
import appeng.api.crafting.IPatternDetails;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import com.appliedenhancements.api.AelisCycleExecutionPlan;
import appeng.crafting.execution.CraftingCpuHelper;
import appeng.crafting.inv.ListCraftingInventory;
import com.appliedenhancements.api.AelisCycleRuntimeController;
import com.appliedenhancements.config.PlannerIntegration;
import java.util.ArrayList;
import java.util.Set;
import net.minecraft.world.level.Level;

/** Worst-case protected input per craft, independent of which valid substitute a batcher selects. */
public final class NativeCycleInputBudget {
    private record Cost(AEKey key, long minimum, long maximum) {}
    private final Cost[] costs;

    public NativeCycleInputBudget(IPatternDetails pattern, Set<AEKey> protectedKeys) {
        var costs = new ArrayList<Cost>();
        for (var key : protectedKeys) {
            long minimum = 0, maximum = 0;
            for (var slot : pattern.getInputs()) {
                long least = Long.MAX_VALUE, most = 0;
                for (var option : slot.getPossibleInputs()) {
                    // AE2 can substitute another component variant of the same primary key.
                    if (key.fuzzyEquals(option.what(), FuzzyMode.IGNORE_ALL)) {
                        most = Math.max(most, option.amount());
                        least = Math.min(least, key.equals(option.what()) ? option.amount() : 0);
                    } else {
                        least = 0;
                    }
                }
                if (most == 0) continue;
                try {
                    maximum = Math.addExact(maximum, Math.multiplyExact(most, slot.getMultiplier()));
                    minimum = Math.addExact(minimum, Math.multiplyExact(least, slot.getMultiplier()));
                } catch (ArithmeticException oversized) {
                    maximum = Long.MAX_VALUE;
                    minimum = 0;
                    break;
                }
            }
            if (maximum > 0) costs.add(new Cost(key, minimum, maximum));
        }
        this.costs = costs.toArray(Cost[]::new);
    }

    /** Zero means use actual guarded AE2 extraction, which can choose an affordable substitute. */
    public long limit(AelisCycleRuntimeController runtime, AelisCycleExecutionPlan.Step step, KeyCounter stock) {
        long limit = step == null ? Long.MAX_VALUE : runtime.remainingCrafts();
        int matched = 0;
        for (var cost : costs) {
            var scheduled = step == null ? null : step.inputsPerCraft().get(cost.key);
            if (scheduled != null) {
                if (cost.maximum != scheduled || cost.minimum != scheduled) return 0;
                for (var variant : stock.findFuzzy(cost.key, FuzzyMode.IGNORE_ALL)) {
                    if (variant.getLongValue() > 0 && !cost.key.equals(variant.getKey())) return 0;
                }
                matched++;
            } else {
                long available = runtime.maximumConsumableAmount(cost.key, stock.get(cost.key));
                limit = Math.min(limit, available / cost.maximum);
            }
        }
        return step == null || matched == step.inputsPerCraft().size() ? limit : 0;
    }

    /** When alternative costs cannot prove a quota, give the executor only one legal set of inputs. */
    public static ListCraftingInventory allocateOne(AelisCycleRuntimeController runtime, AEKey definition,
            IPatternDetails pattern, ListCraftingInventory source, Level level) {
        if (!PlannerIntegration.enabled()) return null;
        var guarded = AelisCycleDispatch.inventory(runtime, definition, source);
        if (guarded == null) return null;
        var inputs = CraftingCpuHelper.extractPatternInputs(pattern, guarded, level, new KeyCounter(), new KeyCounter());
        if (inputs == null) return null;
        var step = runtime.currentStep().orElse(null);
        if (step != null && step.patternDefinition().equals(definition) && !step.inputsPerCraft().isEmpty()) {
            try {
                if (AelisCycleDispatch.dispatchedCrafts(runtime, definition, inputs) != 1) {
                    CraftingCpuHelper.reinjectPatternInputs(source, inputs);
                    return null;
                }
            } catch (IllegalStateException invalid) {
                CraftingCpuHelper.reinjectPatternInputs(source, inputs);
                return null;
            }
        }
        var result = new Allocation();
        for (var slot : inputs) result.list.addAll(slot);
        return result;
    }

    static final class Allocation extends ListCraftingInventory {
        private Allocation() { super(key -> {}); } // Only the durable CPU inventory notifies listeners.
    }

    public static void returnUnused(ListCraftingInventory allocation, ListCraftingInventory source) {
        if (!PlannerIntegration.enabled()) return;
        for (var entry : allocation.list) {
            source.insert(entry.getKey(), entry.getLongValue(), Actionable.MODULATE);
        }
    }
}
