package com.appliedenhancements.runtime;

import static org.junit.jupiter.api.Assertions.*;

import appeng.api.config.Actionable;
import appeng.api.stacks.AEKey;
import appeng.crafting.inv.ListCraftingInventory;
import com.appliedenhancements.api.AelisCycleExecutionPlan;
import com.appliedenhancements.api.AelisCycleRuntimeController;
import com.appliedenhancements.api.AelisCycleSeedPolicy;
import com.appliedenhancements.test.TestAEKey;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class NativeCycleDispatchProgressTest {
    final AEKey pattern = new TestAEKey("pattern"), output = new TestAEKey("output");

    private AelisCycleRuntimeController runtime() {
        return AelisCycleRuntimeController.withCyclePhase(new AelisCycleExecutionPlan(List.of(
                new AelisCycleExecutionPlan.Step(pattern, 8, Map.of(), Set.of())),
                Map.of(), Set.of(), AelisCycleSeedPolicy.MAX_THROUGHPUT,
                new AelisCycleExecutionPlan.Phase(Set.of(), Map.of(pattern, Map.of(output, 1L)))));
    }

    @Test void mixedBatchAndImmediateFinalReturnSettleExactlyOnceAcrossReload() {
        var runtime = runtime();
        var pass = new NativeCycleDispatchProgress(runtime, true);
        var waiting = new ListCraftingInventory(key -> {});
        var stock = new ListCraftingInventory(key -> {});
        runtime.patternDispatched(pattern, 2); // API path eagerly committed part of the native debit
        waiting.list.set(output, 5);
        assertEquals(4, pass.receive(waiting, output, 4, Actionable.SIMULATE));
        assertEquals(5, waiting.list.get(output));
        assertEquals(4, pass.receive(waiting, output, 4, Actionable.MODULATE));
        pass.reconcile(5);
        pass.release(waiting, stock, (key, count, mode) -> {
            runtime.recordReturned(key, waiting.extract(key, count, mode));
            return 0; // Standalone link: caller owns the unforwarded stack.
        });
        assertEquals(4, stock.list.get(output));
        assertEquals(1, waiting.list.get(output));
        var restored = AelisCycleRuntimeController.withCyclePhase(runtime.plan(), runtime.snapshot());
        assertEquals(3, restored.remainingCrafts());
        assertEquals(Map.of(output, 1L), restored.snapshot().pendingOutputs());
        new NativeCycleDispatchProgress(restored, true).reconcile(3);
        restored.recordReturned(output, 3);
        assertFalse(restored.isCyclePhaseComplete());
        restored.recordReturned(output, 1);
        assertTrue(restored.isCyclePhaseComplete());
    }

    @Test void snapshotTakenInsideProviderUsesCommittedNativeQuotaWithoutChangingLiveProgress() {
        var runtime = runtime();
        var pass = new NativeCycleDispatchProgress(runtime, true);
        runtime.patternDispatched(pattern, 8);
        var saved = pass.checkpoint(3);
        assertEquals(5, saved.remainingCrafts());
        assertEquals(Map.of(output, 3L), saved.snapshot().pendingOutputs());
        assertTrue(runtime.isComplete());
        assertEquals(Map.of(output, 8L), runtime.snapshot().pendingOutputs());
    }

    @Test void failedPushCanReturnPriorProductionWithoutInventingCreditForNewWork() {
        var runtime = runtime();
        runtime.patternDispatched(pattern, 1);
        var waiting = new ListCraftingInventory(key -> {});
        var stock = new ListCraftingInventory(key -> {});
        waiting.list.set(output, 1);
        var pass = new NativeCycleDispatchProgress(runtime, true);
        assertEquals(1, pass.receive(waiting, output, 7, Actionable.MODULATE));
        pass.reconcile(0);
        waiting.list.set(output, Long.MAX_VALUE); // independent obligations posted during push
        pass.release(waiting, stock, (key, count, mode) -> {
            runtime.recordReturned(key, waiting.extract(key, count, mode));
            return count;
        });
        assertEquals(Long.MAX_VALUE, waiting.list.get(output));
        assertEquals(0, stock.list.get(output));
        assertEquals(7, runtime.remainingCrafts());
        assertTrue(runtime.snapshot().pendingOutputs().isEmpty());
    }
}
