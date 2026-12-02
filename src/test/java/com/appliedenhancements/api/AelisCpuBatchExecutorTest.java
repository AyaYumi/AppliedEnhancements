package com.appliedenhancements.api;

import static org.junit.jupiter.api.Assertions.*;

import appeng.api.config.Actionable;
import appeng.api.config.PowerMultiplier;
import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.energy.IEnergySource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.inv.ListCraftingInventory;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("integration-enabled")
class AelisCpuBatchExecutorTest {
    private static AEItemKey SEED, PRODUCT, CUP;
    private static Pattern GROW, NEXT;

    @BeforeAll
    static void bootstrap() {
        LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        SEED = AEItemKey.of(Items.EMERALD);
        PRODUCT = AEItemKey.of(Items.DIAMOND);
        CUP = AEItemKey.of(Items.BUCKET);
        GROW = new Pattern(AEItemKey.of(Items.PAPER),
                new IPatternDetails.IInput[]{new Input(1, null), new Input(2, CUP)},
                List.of(new GenericStack(SEED, 9), new GenericStack(PRODUCT, 4)));
        NEXT = new Pattern(AEItemKey.of(Items.BOOK), new IPatternDetails.IInput[]{new Input(1, null)},
                List.of(new GenericStack(PRODUCT, 1)));
    }

    @Test
    void acceptsOneBatchAndRegistersEveryReturnBeforeDispatch() {
        var cpu = new Cpu(10, 3, 100);
        assertEquals(0, cpu.dispatch(NEXT, 8, (pattern, inputs, crafts, own) -> fail("future step")));
        assertEquals(3, cpu.dispatch(GROW, 8, (pattern, inputs, crafts, own) -> {
            assertEquals(3, crafts);
            assertEquals(3, inputs[0].get(SEED));
            assertEquals(6, inputs[1].get(SEED));
            assertEquals(1, cpu.stock.list.get(SEED));
            assertEquals(27, cpu.waiting.get(SEED));
            assertEquals(12, cpu.waiting.get(PRODUCT));
            assertEquals(6, cpu.waiting.get(CUP));
            assertEquals(NEXT.getDefinition(), cpu.runtime.currentStep().orElseThrow().patternDefinition());
            own.run();
            cpu.returnItems(SEED, 9);
        }));
        assertEquals(97, cpu.tasks);
        assertEquals(9, cpu.charged);
        assertEquals(10, cpu.stock.list.get(SEED));
        assertEquals(18, cpu.waiting.get(SEED));
        assertEquals(18L, cpu.runtime.snapshot().pendingOutputs().get(SEED));
    }

    @Test
    void oneFundedCopyFallsBackUntilFeedbackActuallyReturns() {
        var cpu = new Cpu(3, 6, 100);
        assertEquals(0, cpu.dispatch(GROW, 6, (pattern, inputs, crafts, own) -> fail("unfunded batch")));
        var context = AelisBatchExecutionContext.acquire(cpu.runtime, GROW.getDefinition(), cpu.stock);
        assertEquals(3, context.inventory().extract(SEED, 3, Actionable.MODULATE));
        var single = new KeyCounter();
        single.add(SEED, 3);
        try (var dispatch = context.beginDispatch(new KeyCounter[]{single}, 1)) {
            cpu.waiting.add(SEED, 9);
            dispatch.accepted();
        }
        assertEquals(0, cpu.dispatch(GROW, 6, (pattern, inputs, crafts, own) -> fail("feedback still in flight")));
        cpu.returnItems(SEED, 9);
        assertEquals(3, cpu.dispatch(GROW, 6, (pattern, inputs, crafts, own) -> own.run()));
        assertEquals(2, cpu.runtime.remainingCrafts());
        assertEquals(0, cpu.stock.list.get(SEED));
    }

    @Test
    void rejectionRefundsOnlyNewInputsAndKeepsAnEarlierReturnSettled() {
        var cpu = new Cpu(20, 6, 100);
        cpu.runtime.patternDispatched(GROW.getDefinition(), 1);
        cpu.waiting.add(SEED, 9);
        cpu.waiting.add(PRODUCT, 4);
        assertEquals(0, cpu.dispatch(GROW, 4, (pattern, inputs, crafts, own) -> cpu.returnItems(SEED, 9)));
        assertEquals(29, cpu.stock.list.get(SEED));
        assertEquals(100, cpu.tasks);
        assertEquals(0, cpu.charged);
        assertEquals(0, cpu.waiting.get(SEED));
        assertEquals(4, cpu.waiting.get(PRODUCT));
        assertEquals(0, cpu.waiting.get(CUP));
        assertEquals(Map.of(PRODUCT, 4L), cpu.runtime.snapshot().pendingOutputs());
        assertEquals(5, cpu.runtime.remainingCrafts());
    }

    @Test
    void providerAndPowerBoundsLimitTheBatchAndOwnershipSurvivesAnException() {
        for (long providerLimit : new long[]{3, 8}) {
            var cpu = new Cpu(30, 8, 12);
            long expected = Math.min(providerLimit, 4);
            assertThrows(IllegalStateException.class, () -> cpu.dispatch(GROW, providerLimit, (pattern, inputs, crafts, own) -> {
                assertEquals(expected, crafts);
                own.run();
                throw new IllegalStateException("provider failed after accepting");
            }));
            assertEquals(100 - expected, cpu.tasks);
            assertEquals(8 - expected, cpu.runtime.remainingCrafts());
            assertEquals(3 * expected, cpu.charged);
            assertEquals(30 - 3 * expected, cpu.stock.list.get(SEED));
            assertEquals(4 * expected, cpu.waiting.get(PRODUCT));
        }
    }

    private static final class Cpu implements IEnergySource {
        private final AelisCycleRuntimeController runtime;
        private final ListCraftingInventory stock = new ListCraftingInventory(key -> {});
        private final KeyCounter waiting = new KeyCounter();
        private final double power;
        private long tasks = 100;
        private double charged;

        Cpu(long seeds, long stepCrafts, double power) {
            this.power = power;
            stock.insert(SEED, seeds, Actionable.MODULATE);
            runtime = AelisCycleRuntimeController.withCyclePhase(new AelisCycleExecutionPlan(List.of(
                    new AelisCycleExecutionPlan.Step(GROW.getDefinition(), stepCrafts, Map.of(SEED, 3L), Set.of(SEED)),
                    new AelisCycleExecutionPlan.Step(NEXT.getDefinition(), 2, Map.of(SEED, 1L), Set.of())),
                    Map.of(SEED, 1L), Set.of(SEED), AelisCycleSeedPolicy.PRESERVE_MINIMUM,
                    new AelisCycleExecutionPlan.Phase(Set.of(), Map.of(
                            GROW.getDefinition(), Map.of(SEED, 9L, PRODUCT, 4L), NEXT.getDefinition(), Map.of(PRODUCT, 1L)))));
        }

        long dispatch(Pattern pattern, long maximum, AelisCpuBatchExecutor.Delivery provider) {
            return AelisCpuBatchExecutor.tryDispatch(runtime, pattern, stock, waiting, null, maximum,
                    this, provider, (crafts, outputs, remainders) -> tasks -= crafts);
        }

        void returnItems(AEKey key, long amount) {
            assertTrue(waiting.get(key) >= amount);
            waiting.remove(key, amount);
            runtime.recordReturned(key, amount);
            stock.insert(key, amount, Actionable.MODULATE);
        }

        @Override public double extractAEPower(double amount, Actionable mode, PowerMultiplier multiplier) {
            var available = Math.min(amount, power - charged);
            if (mode == Actionable.MODULATE) charged += available;
            return available;
        }
    }

    private record Input(long getMultiplier, AEKey remainder) implements IPatternDetails.IInput {
        @Override public GenericStack[] getPossibleInputs() { return new GenericStack[]{new GenericStack(SEED, 1)}; }
        @Override public boolean isValid(AEKey key, Level level) { return key.equals(SEED); }
        @Override public AEKey getRemainingKey(AEKey template) { return remainder; }
    }

    private record Pattern(AEItemKey getDefinition, IInput[] getInputs, List<GenericStack> getOutputs)
            implements IPatternDetails {}
}
