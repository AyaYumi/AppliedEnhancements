package com.appliedenhancements.runtime;

import static org.junit.jupiter.api.Assertions.*;

import appeng.api.config.Actionable;
import appeng.api.crafting.IPatternDetails;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.execution.CraftingCpuHelper;
import appeng.crafting.execution.ElapsedTimeTracker;
import appeng.crafting.inv.ListCraftingInventory;
import com.appliedenhancements.api.AelisCpuBatchExecutor;
import com.appliedenhancements.api.AelisCycleExecutionPlan;
import com.appliedenhancements.api.AelisCycleRuntimeController;
import com.appliedenhancements.api.AelisCycleSeedPolicy;
import com.appliedenhancements.mixin.ExecutingCraftingJobCycleAccessor;
import com.appliedenhancements.mixin.ExecutingCraftingTaskProgressAccessor;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("integration-enabled")
class NativeAelisBatchDispatchTest {
    private static AEItemKey input, output, remainder;
    private static Pattern pattern;

    @BeforeAll
    static void bootstrap() {
        LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        input = AEItemKey.of(Items.WATER_BUCKET);
        output = AEItemKey.of(Items.DIAMOND);
        remainder = AEItemKey.of(Items.BUCKET);
        pattern = new Pattern(AEItemKey.of(Items.PAPER), new IPatternDetails.IInput[]{new Input()},
                List.of(new GenericStack(output, 2)));
    }

    @Test void acyclicFinalCanReturnSynchronouslyWithoutRepostingOrClosingTheLiveTask() {
        var cpu = new Cpu(5, 5);
        assertFalse(cpu.dispatch.deferFinishDuringPush(), "ordinary completion is not intercepted");
        assertEquals(1, cpu.push(null, (p, inputs, crafts, own) -> {
            assertEquals(5, crafts);
            assertEquals(5, inputs[0].get(input));
            own.run();
            assertEquals(10, cpu.waiting.extract(output, 10, Actionable.MODULATE));
            assertTrue(cpu.dispatch.deferFinishDuringPush(), "don't destroy the job before its debit");
            assertTrue(cpu.snapshot().getCompound("job").getBoolean("suspended"), "unresolved in-push save");
        }));
        assertNull(cpu.failure);
        assertTrue(cpu.full.isEmpty());
        assertEquals(0, cpu.stock.list.get(input));
        assertEquals(0, cpu.waiting.list.get(output));
        assertEquals(5, cpu.waiting.list.get(remainder));
        assertEquals(5, cpu.newRemainders);
        assertEquals(5, cpu.charged);
        assertFalse(cpu.dispatch.pushing());
        assertFalse(cpu.dispatch.deferFinishDuringPush());
        var saved = cpu.snapshot();
        assertFalse(saved.getCompound("job").getBoolean("suspended"));
        var restored = NativeAelisBatchDispatch.read(saved, false);
        assertNotNull(restored);
        assertTrue(restored.deferredFinish());
        assertFalse(restored.pushing());
    }

    @Test void rejectionOrOnlyOneFundedCopyLeavesExactlyOneNativeSingleToAccount() {
        for (long stock : new long[]{1, 3}) {
            var cpu = new Cpu(7, stock);
            cpu.waiting.list.add(output, 2); // an earlier commit can settle during a failed attempt
            boolean[] offered = {false};
            int result = cpu.push(null, (p, inputs, crafts, own) -> {
                offered[0] = true;
                assertEquals(stock, crafts);
                assertEquals(2, cpu.waiting.extract(output, 2, Actionable.MODULATE));
            });
            assertEquals(stock > 1, offered[0]);
            assertEquals(NativeAelisBatchDispatch.NATIVE_SINGLE, result);
            assertNull(cpu.failure);
            assertEquals(7, cpu.full.get(pattern).value);
            assertEquals(stock, cpu.stock.list.get(input));
            assertEquals(0, cpu.charged);
            assertEquals(0, cpu.newRemainders);
            var produced = new KeyCounter();
            var containers = new KeyCounter();
            var single = CraftingCpuHelper.extractPatternInputs(pattern, cpu.stock, null, produced, containers);
            assertNotNull(single);
            assertEquals(1, single[0].get(input));
            cpu.waiting.list.addAll(produced);
            cpu.waiting.list.addAll(containers);
            cpu.full.get(pattern).value--;
            assertEquals(6, cpu.full.get(pattern).value);
            assertEquals(stock - 1, cpu.stock.list.get(input));
            assertEquals(stock == 1 ? 4 : 2, cpu.waiting.list.get(output));
            assertEquals(1, cpu.waiting.list.get(remainder));
        }
    }

    @Test void ambiguousProviderExceptionKeepsItsDebitAndNeverAdmitsTheSinglePath() {
        var cpu = new Cpu(9, 4);
        var failure = new IllegalStateException("provider failed after accepting");
        assertEquals(1, cpu.push(null, (p, inputs, crafts, own) -> {
            own.run();
            throw failure;
        }));
        assertSame(failure, cpu.failure);
        assertEquals(5, cpu.full.get(pattern).value);
        assertEquals(0, cpu.stock.list.get(input));
        assertEquals(8, cpu.waiting.list.get(output));
        assertEquals(4, cpu.newRemainders);
        assertEquals(4, cpu.charged);
        assertFalse(cpu.dispatch.pushing());
    }

    @Test void nativeBatchDebitsOnlyTheProjectedQuotaAndReconcilesItsEarlyCycleReturnOnce() {
        var cpu = new Cpu(12, 8);
        var definition = pattern.getDefinition();
        var runtime = AelisCycleRuntimeController.withCyclePhase(new AelisCycleExecutionPlan(List.of(
                new AelisCycleExecutionPlan.Step(definition, 5, Map.of(input, 1L), Set.of(input))),
                Map.of(), Set.of(input), AelisCycleSeedPolicy.MAX_THROUGHPUT,
                new AelisCycleExecutionPlan.Phase(Set.of(), Map.of(definition, Map.of(output, 2L)))));
        var window = new NativeCycleTaskWindow(cpu, runtime);
        var pass = new NativeCycleDispatchProgress(runtime, true);
        try (var quota = window.open(pattern, 3)) {
            assertEquals(1, cpu.push(runtime, (p, inputs, crafts, own) -> {
                assertEquals(3, crafts);
                own.run();
                assertEquals(4, pass.receive(cpu.waiting, output, 4, Actionable.MODULATE));
                assertEquals(5, pass.checkpoint(quota.used()).remainingCrafts());
            }));
            assertNull(cpu.failure);
            assertEquals(3, quota.used());
            assertTrue(cpu.tasks.isEmpty(), "exhausted projection, not the full task");
            assertEquals(2, pass.checkpoint(quota.used()).remainingCrafts());
            pass.reconcile(quota.used());
            pass.release(cpu.waiting, cpu.stock, (key, amount, mode) -> {
                long claimed = cpu.waiting.extract(key, amount, mode);
                runtime.recordReturned(key, claimed);
                return claimed;
            });
        }
        assertSame(cpu.full, cpu.tasks);
        assertEquals(9, cpu.full.get(pattern).value);
        assertEquals(2, runtime.remainingCrafts());
        assertEquals(2, cpu.waiting.list.get(output));
        assertEquals(Map.of(output, 2L), runtime.snapshot().pendingOutputs());
        assertNull(NativeAelisBatchDispatch.read(new CompoundTag(), false));
        assertNotNull(NativeAelisBatchDispatch.read(new CompoundTag(), true), "pre-marker saved cycle");
    }

    private static final class Cpu implements ExecutingCraftingJobCycleAccessor {
        final NativeAelisBatchDispatch dispatch = new NativeAelisBatchDispatch();
        final ListCraftingInventory stock = new ListCraftingInventory(k -> {});
        final ListCraftingInventory waiting = new ListCraftingInventory(k -> {});
        final Map<IPatternDetails, Progress> full = new LinkedHashMap<>();
        Map<IPatternDetails, ?> tasks = full;
        Throwable failure;
        long newRemainders;
        double charged;

        Cpu(long taskCount, long available) {
            var progress = new Progress();
            progress.value = taskCount;
            full.put(pattern, progress);
            stock.list.set(input, available);
        }

        int push(AelisCycleRuntimeController runtime, AelisCpuBatchExecutor.Delivery provider) {
            var it = tasks.entrySet().iterator();
            var task = it.next();
            return dispatch.tryTask(it, (ExecutingCraftingTaskProgressAccessor) task.getValue(),
                    (limit, accounting) -> AelisCpuBatchExecutor.tryDispatch(runtime, task.getKey(), stock,
                            waiting.list, null, limit, (amount, mode, multiplier) -> {
                                if (mode == Actionable.MODULATE) charged += amount;
                                return amount;
                            }, provider, accounting),
                    (crafts, outputs, remainders) -> newRemainders += remainders.get(remainder),
                    fault -> failure = fault);
        }

        CompoundTag snapshot() {
            var cpu = new CompoundTag();
            cpu.put("job", new CompoundTag());
            dispatch.write(cpu);
            return cpu;
        }

        @Override public Map<IPatternDetails, ?> appliedenhancements$getTasks() { return tasks; }
        @Override public void appliedenhancements$setTasks(Map<IPatternDetails, ?> value) { tasks = value; }
        @Override public ListCraftingInventory appliedenhancements$getWaitingFor() { return waiting; }
        @Override public GenericStack appliedenhancements$getFinalOutput() { return new GenericStack(output, 2); }
        @Override public long appliedenhancements$getRemainingAmount() { throw new AssertionError(); }
        @Override public ElapsedTimeTracker appliedenhancements$getTimeTracker() { throw new AssertionError(); }
    }

    private static final class Progress implements ExecutingCraftingTaskProgressAccessor {
        long value;
        @Override public long appliedenhancements$getValue() { return value; }
        @Override public void appliedenhancements$setValue(long value) { this.value = value; }
    }

    private static final class Input implements IPatternDetails.IInput {
        @Override public GenericStack[] getPossibleInputs() { return new GenericStack[]{new GenericStack(input, 1)}; }
        @Override public long getMultiplier() { return 1; }
        @Override public boolean isValid(AEKey key, Level level) { return input.equals(key); }
        @Override public AEKey getRemainingKey(AEKey key) { return remainder; }
    }

    private record Pattern(AEItemKey getDefinition, IInput[] getInputs, List<GenericStack> getOutputs)
            implements IPatternDetails {}
}
