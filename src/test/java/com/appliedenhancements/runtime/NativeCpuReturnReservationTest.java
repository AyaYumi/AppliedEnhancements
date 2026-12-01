package com.appliedenhancements.runtime;

import static org.junit.jupiter.api.Assertions.*;

import appeng.api.config.Actionable;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.inv.ListCraftingInventory;
import com.appliedenhancements.api.AelisBatchExecutionContext;
import com.appliedenhancements.api.AelisCycleExecutionPlan;
import com.appliedenhancements.api.AelisCycleRuntimeController;
import com.appliedenhancements.api.AelisCycleSeedPolicy;
import com.appliedenhancements.test.TestAEKey;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class NativeCpuReturnReservationTest {
    private final AEKey rod = new TestAEKey("blaze_rod");
    private final AEKey powder = new TestAEKey("blaze_powder");
    private final AEKey diamond = new TestAEKey("diamond");
    private final AEKey redMatter = new TestAEKey("red_matter");
    private final AEKey grind = new TestAEKey("grind");
    private final AEKey convert = new TestAEKey("convert");
    private final AEKey replenish = new TestAEKey("replenish");

    @Tag("integration-enabled")
    @Test
    void ordinaryFuelReturnedDuringPushCanFeedACycleThatDeliversAnIntermediate() {
        var plan = new AelisCycleExecutionPlan(List.of(
                new AelisCycleExecutionPlan.Step(convert, 1, Map.of(redMatter, 1L), Set.of()),
                new AelisCycleExecutionPlan.Step(replenish, 1, Map.of(diamond, 1L), Set.of())),
                Map.of(redMatter, 1L), Set.of(diamond, redMatter), AelisCycleSeedPolicy.PRESERVE_MINIMUM,
                new AelisCycleExecutionPlan.Phase(Set.of(grind), Map.of(
                        convert, Map.of(diamond, 2L), replenish, Map.of(redMatter, 1L))));
        var runtime = AelisCycleRuntimeController.withCyclePhase(plan);
        var stock = inventory();
        stock.insert(rod, 1, Actionable.MODULATE);
        stock.insert(redMatter, 1, Actionable.MODULATE);
        var waiting = inventory();

        var fuel = AelisBatchExecutionContext.acquire(runtime, grind, stock);
        assertEquals(1, fuel.inventory().extract(rod, 1, Actionable.MODULATE));
        var powderOutputs = amounts(powder, 2);
        try (var dispatch = fuel.beginDispatch(new KeyCounter[]{amounts(rod, 1)}, 1)) {
            var reserved = NativeCpuReturnReservation.reserve(waiting.list, powderOutputs, new KeyCounter());
            assertEquals(2, waiting.extract(powder, 2, Actionable.SIMULATE));
            long returned = waiting.extract(powder, 2, Actionable.MODULATE);
            stock.insert(powder, returned, Actionable.MODULATE);
            runtime.recordReturned(powder, returned);
            var settled = NativeCpuReturnReservation.release(waiting.list, reserved);
            dispatch.accepted();
            post(waiting, settled, powderOutputs);
        }
        assertTrue(waiting.list.isEmpty());

        var conversion = AelisBatchExecutionContext.acquire(runtime, convert, stock);
        assertEquals(2, conversion.inventory().extract(powder, 2, Actionable.MODULATE));
        assertEquals(1, conversion.inventory().extract(redMatter, 1, Actionable.MODULATE));
        var diamonds = amounts(diamond, 2);
        try (var dispatch = conversion.beginDispatch(new KeyCounter[]{amounts(redMatter, 1), powderOutputs}, 1)) {
            var reserved = NativeCpuReturnReservation.reserve(waiting.list, diamonds, new KeyCounter());
            var settled = NativeCpuReturnReservation.release(waiting.list, reserved);
            assertNull(settled); // This machine returns its output on a later tick.
            dispatch.accepted();
            post(waiting, settled, diamonds);
        }
        long returned = waiting.extract(diamond, 2, Actionable.MODULATE);
        long retained = runtime.amountToRetain(diamond, returned, 0);
        assertEquals(1, returned - retained);
        stock.insert(diamond, retained, Actionable.MODULATE);
        runtime.recordReturned(diamond, returned);
        assertFalse(runtime.isCyclePhaseComplete());

        var last = AelisBatchExecutionContext.acquire(runtime, replenish, stock);
        assertEquals(1, last.inventory().extract(diamond, 1, Actionable.MODULATE));
        try (var dispatch = last.beginDispatch(new KeyCounter[]{amounts(diamond, 1)}, 1)) {
            var restoredSeed = amounts(redMatter, 1);
            var reserved = NativeCpuReturnReservation.reserve(waiting.list, restoredSeed, new KeyCounter());
            long seedReturned = waiting.extract(redMatter, 1, Actionable.MODULATE);
            stock.insert(redMatter, seedReturned, Actionable.MODULATE);
            runtime.recordReturned(redMatter, seedReturned);
            var settled = NativeCpuReturnReservation.release(waiting.list, reserved);
            dispatch.accepted();
            post(waiting, settled, restoredSeed);
        }
        assertTrue(runtime.isCyclePhaseComplete());
        assertTrue(waiting.list.isEmpty());
        assertEquals(1, stock.list.get(redMatter));
    }

    @Test
    void sameKeyOutputAndContainerShareTheEarlyReturnCredit() {
        var waiting = inventory();
        waiting.insert(powder, 2, Actionable.MODULATE);
        var outputs = amounts(powder, 3);
        var containers = amounts(powder, 2);
        containers.add(rod, 1);
        var reserved = NativeCpuReturnReservation.reserve(waiting.list, outputs, containers);
        assertEquals(7, waiting.extract(powder, 7, Actionable.SIMULATE));
        assertEquals(6, waiting.extract(powder, 6, Actionable.MODULATE));
        assertEquals(1, waiting.extract(rod, 1, Actionable.MODULATE));
        var settled = NativeCpuReturnReservation.release(waiting.list, reserved);
        assertTrue(waiting.list.isEmpty());
        post(waiting, settled, outputs);
        post(waiting, settled, containers);
        assertEquals(1, waiting.list.get(powder));
        assertEquals(0, waiting.list.get(rod));
        assertEquals(3, outputs.get(powder));
        assertEquals(2, containers.get(powder));
    }

    @Test
    void reservationsRejectOverflowWithoutTouchingOtherExpectedKeys() {
        var waiting = amounts(diamond, Long.MAX_VALUE - 2);
        var outputs = amounts(diamond, 2);
        var containers = amounts(diamond, 1);
        containers.add(powder, 8);
        assertNull(NativeCpuReturnReservation.reserve(waiting, outputs, containers));
        assertEquals(Long.MAX_VALUE - 2, waiting.get(diamond));
        assertEquals(0, waiting.get(powder));
        assertNotNull(NativeCpuReturnReservation.reserve(waiting, outputs, new KeyCounter()));
        assertEquals(Long.MAX_VALUE, waiting.get(diamond));
    }

    @Tag("integration-enabled")
    @Test
    void rejectedProvidersCanFinishEarlierSharedAndUnrelatedOutputsBeforeRetryAndRestore() {
        var plan = new AelisCycleExecutionPlan(List.of(
                new AelisCycleExecutionPlan.Step(convert, 1, Map.of(), Set.of()),
                new AelisCycleExecutionPlan.Step(replenish, 1, Map.of(), Set.of())),
                Map.of(), Set.of(), AelisCycleSeedPolicy.MAX_THROUGHPUT,
                new AelisCycleExecutionPlan.Phase(Set.of(), Map.of(
                        convert, Map.of(powder, 2L, diamond, 1L), replenish, Map.of(powder, 3L))));
        var runtime = AelisCycleRuntimeController.withCyclePhase(plan);
        runtime.patternDispatched(convert, 1);
        var waiting = inventory();
        waiting.insert(powder, 2, Actionable.MODULATE);
        waiting.insert(diamond, 1, Actionable.MODULATE);
        var outputs = amounts(powder, 3);

        for (int i = 0; i < 2; i++) {
            try (var rejected = AelisBatchExecutionContext.beginProviderDispatch(runtime, replenish, new KeyCounter[0])) {
                var reserved = NativeCpuReturnReservation.reserve(waiting.list, outputs, new KeyCounter());
                runtime.recordReturned(powder, waiting.extract(powder, 1, Actionable.MODULATE));
                runtime.recordReturned(diamond, waiting.extract(diamond, 1, Actionable.MODULATE));
                assertNull(NativeCpuReturnReservation.release(waiting.list, reserved));
            }
            assertEquals(replenish, runtime.currentStep().orElseThrow().patternDefinition());
            assertEquals(1, runtime.remainingCrafts());
            assertEquals(1 - i, waiting.list.get(powder));
            assertEquals(i == 0 ? Map.of(powder, 1L) : Map.of(), runtime.snapshot().pendingOutputs());
        }
        var restored = AelisCycleRuntimeController.withCyclePhase(plan, runtime.snapshot());
        assertSame(restored, AelisCycleRuntimePreparation.reconcileNativeReturns(restored, waiting.list));
        try (var accepted = AelisBatchExecutionContext.beginProviderDispatch(restored, replenish, new KeyCounter[0])) {
            var reserved = NativeCpuReturnReservation.reserve(waiting.list, outputs, new KeyCounter());
            restored.recordReturned(powder, waiting.extract(powder, 2, Actionable.MODULATE));
            var settled = NativeCpuReturnReservation.release(waiting.list, reserved);
            accepted.accepted();
            post(waiting, settled, outputs);
        }
        assertFalse(restored.isCyclePhaseComplete());
        restored.recordReturned(powder, waiting.extract(powder, 1, Actionable.MODULATE));
        assertTrue(restored.isCyclePhaseComplete());
        assertTrue(waiting.list.isEmpty());
    }

    @Test
    void oldSaveReconcilesOnlyStaleReturnsAndKeepsRealOutstandingProduction() {
        var plan = new AelisCycleExecutionPlan(List.of(new AelisCycleExecutionPlan.Step(convert, 2, Map.of(), Set.of())),
                Map.of(), Set.of(), AelisCycleSeedPolicy.MAX_THROUGHPUT,
                new AelisCycleExecutionPlan.Phase(Set.of(), Map.of(convert, Map.of(powder, 3L, diamond, 1L))));
        var saved = AelisCycleRuntimeController.withCyclePhase(plan,
                new AelisCycleRuntimeController.State(1, 0, Map.of(powder, 6L, diamond, 2L)));
        var waiting = amounts(powder, 1);
        waiting.add(rod, 4);
        var repaired = AelisCycleRuntimePreparation.reconcileNativeReturns(saved, waiting);
        assertTrue(repaired.isComplete());
        assertFalse(repaired.isCyclePhaseComplete());
        assertEquals(Map.of(powder, 1L), repaired.snapshot().pendingOutputs());
        assertEquals(4, waiting.get(rod));
        repaired.recordReturned(powder, 1);
        assertTrue(repaired.isCyclePhaseComplete());
    }

    private static void post(ListCraftingInventory waiting, KeyCounter settled, KeyCounter amounts) {
        for (var entry : amounts) {
            var key = entry.getKey();
            long count = NativeCpuReturnReservation.remainingToPost(settled, key, entry.getLongValue());
            if (count > 0) waiting.insert(key, count, Actionable.MODULATE);
        }
    }

    private static ListCraftingInventory inventory() {
        return new ListCraftingInventory(ignored -> {});
    }

    private static KeyCounter amounts(AEKey key, long amount) {
        var amounts = new KeyCounter();
        amounts.add(key, amount);
        return amounts;
    }
}
