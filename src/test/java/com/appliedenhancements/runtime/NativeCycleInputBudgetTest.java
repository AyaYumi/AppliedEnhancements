package com.appliedenhancements.runtime;

import static org.junit.jupiter.api.Assertions.*;

import appeng.api.config.Actionable;
import appeng.api.crafting.IPatternDetails;
import appeng.api.stacks.*;
import appeng.crafting.inv.ListCraftingInventory;
import com.appliedenhancements.api.*;
import com.appliedenhancements.test.TestAEKey;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class NativeCycleInputBudgetTest {
    private final AEKey seed = new TestAEKey("seed", AEKeyType.items());
    private final AEKey substitute = new TestAEKey("alternative", AEKeyType.items());
    private final AEKey cycle = new TestAEKey("cycle");
    private final AEKey prerequisite = new TestAEKey("prerequisite");

    private record Recipe(IPatternDetails.IInput[] inputs) implements IPatternDetails {
        @Override public IInput[] getInputs() { return inputs; }
        @Override public AEItemKey getDefinition() { return null; } // Budget uses only the input contract.
        @Override public List<GenericStack> getOutputs() { return List.of(); }
    }

    private AelisCycleRuntimeController runtime() {
        return AelisCycleRuntimeController.withCyclePhase(new AelisCycleExecutionPlan(List.of(
                new AelisCycleExecutionPlan.Step(cycle, 3, Map.of(seed, 1L), Set.of())),
                Map.of(seed, 1L), Set.of(seed), AelisCycleSeedPolicy.PRESERVE_MINIMUM,
                new AelisCycleExecutionPlan.Phase(Set.of(prerequisite), Map.of(cycle, Map.of(seed, 1L)))));
    }

    private IPatternDetails.IInput slot(long multiplier, GenericStack... options) {
        return new IPatternDetails.IInput() {
            public long getMultiplier() { return multiplier; }
            public GenericStack[] getPossibleInputs() { return options; }
            public boolean isValid(AEKey key, Level level) { return key == seed || key == substitute; }
            public AEKey getRemainingKey(AEKey key) { return null; }
        };
    }

    @Test void batchCannotSpendTheNextStepsSeedEvenIfAProviderSelectsTheMostExpensiveAlternative() {
        var runtime = runtime();
        var stock = new KeyCounter();
        stock.set(seed, 14);
        var cost = new NativeCycleInputBudget(new Recipe(new IPatternDetails.IInput[]{
                slot(2, new GenericStack(seed, 2), new GenericStack(substitute, 1)),
                slot(1, new GenericStack(seed, 1))}), Set.of(seed));
        // Each craft may take 5 seeds. Of 14, one is reserved. A third batch would cross that floor.
        assertEquals(2, cost.limit(runtime, null, stock));
        stock.set(seed, 5);
        assertEquals(0, cost.limit(runtime, null, stock));
        assertEquals(0, cost.limit(runtime, runtime.currentStep().orElseThrow(), stock));
    }

    @Tag("integration-enabled")
    @Test void ambiguousPrerequisiteCanUseASubstituteWithoutLendingTheBatcherTheLastSeed() {
        var runtime = runtime();
        var stock = new ListCraftingInventory(key -> {});
        stock.list.set(seed, 1);
        stock.list.set(substitute, 6);
        var recipe = new Recipe(new IPatternDetails.IInput[]{
                slot(2, new GenericStack(seed, 1), new GenericStack(substitute, 1))});
        assertEquals(0, new NativeCycleInputBudget(recipe, Set.of(seed)).limit(runtime, null, stock.list));
        var allocated = NativeCycleInputBudget.allocateOne(runtime, prerequisite, recipe, stock, null);
        assertNotNull(allocated);
        assertEquals(1, stock.list.get(seed));
        assertEquals(0, allocated.list.get(seed));
        assertEquals(2, allocated.list.get(substitute));
        assertEquals(4, stock.list.get(substitute));
        NativeCycleInputBudget.returnUnused(allocated, stock); // provider refused the legal substitute
        assertEquals(6, stock.list.get(substitute));
    }
}
