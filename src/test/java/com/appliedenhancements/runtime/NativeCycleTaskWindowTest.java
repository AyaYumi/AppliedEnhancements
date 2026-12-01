package com.appliedenhancements.runtime;

import static org.junit.jupiter.api.Assertions.*;

import appeng.api.crafting.IPatternDetails;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.crafting.execution.ElapsedTimeTracker;
import appeng.crafting.inv.ListCraftingInventory;
import com.appliedenhancements.api.AelisCycleExecutionPlan;
import com.appliedenhancements.api.AelisCycleRuntimeController;
import com.appliedenhancements.api.AelisCycleSeedPolicy;
import com.appliedenhancements.mixin.ExecutingCraftingJobCycleAccessor;
import com.appliedenhancements.mixin.ExecutingCraftingTaskProgressAccessor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Items;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class NativeCycleTaskWindowTest {
    private static AEItemKey active, future, prerequisite, consumer, seed;

    @BeforeAll
    static void bootstrap() {
        LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        active = AEItemKey.of(Items.PAPER);
        future = AEItemKey.of(Items.BOOK);
        prerequisite = AEItemKey.of(Items.COAL);
        consumer = AEItemKey.of(Items.DIAMOND);
        seed = AEItemKey.of(Items.EMERALD);
    }

    @Test
    void activeVariantsPrecedeOnlyPhasePrerequisitesWithoutRescanningTheJob() {
        var job = new Job();
        var blocked = job.add(consumer, 5);
        var next = job.add(future, 1);
        var fuel1 = job.add(prerequisite, 3);
        var current1 = job.add(active, 2);
        var fuel2 = job.add(prerequisite, 4);
        var current2 = job.add(active, 3);
        var runtime = runtime(step(active, 5), step(future, 1));
        var window = new NativeCycleTaskWindow(job, runtime);
        blocked.allowDefinitionRead = next.allowDefinitionRead = false;

        var pass = window.candidates();
        assertSame(current1, pass.next());
        try (var rejected = window.open(current1, Long.MAX_VALUE)) {
            assertEquals(2, rejected.quota());
            assertEquals(0, rejected.used());
            assertEquals(Set.of(current1), job.tasks.keySet());
            assertThrows(IllegalStateException.class, window::candidates);
            assertThrows(IllegalStateException.class, () -> window.open(fuel1, 1));
        }
        assertEquals(2, job.full.get(current1).value);
        assertSame(current2, pass.next());
        assertSame(fuel1, pass.next());
        // If this prerequisite progresses and ends the pass, the next pass still prefers the cycle;
        // if it is blocked again, the other prerequisite gets the next opportunity.
        var retry = window.candidates();
        assertSame(current1, retry.next());
        assertSame(current2, retry.next());
        assertSame(fuel2, retry.next());
        assertSame(fuel1, retry.next());
        assertNull(retry.next());
    }

    @Test
    void removingAnExhaustedQuotaLeavesFutureOccurrencesOfTheSameDefinitionIntact() {
        var job = new Job();
        var a = job.add(active, 6);
        var b = job.add(future, 1);
        var runtime = runtime(step(active, 2), step(future, 1), step(active, 2));
        var window = new NativeCycleTaskWindow(job, runtime);
        for (var expected : List.of(a, b, a)) {
            assertSame(expected, window.candidates().next());
            var attempt = window.open(expected, Long.MAX_VALUE);
            try (attempt) {
                assertEquals(expected == b ? 1 : 2, attempt.quota());
                // Native batchers may just remove their entry rather than write zero first.
                var iterator = job.tasks.entrySet().iterator();
                iterator.next();
                iterator.remove();
                assertEquals(attempt.quota(), attempt.used());
            }
            runtime.patternDispatched(expected.definition, attempt.used());
            assertSame(job.full, job.tasks);
        }
        assertEquals(2, job.full.get(a).value);
        assertFalse(job.full.containsKey(b));
        assertNull(window.candidates().next(), "surplus cyclic tasks cannot run while outputs are in flight");
        runtime.recordReturned(seed, 5);
        assertTrue(runtime.isCyclePhaseComplete());
        assertTrue(runtime.hasActiveSeedProtection());
        assertSame(a, window.candidates().next());
        try (var ordinary = window.open(a, Long.MAX_VALUE)) {
            assertEquals(2, ordinary.quota());
            ((ExecutingCraftingTaskProgressAccessor) job.tasks.remove(a)).appliedenhancements$setValue(0);
            assertEquals(2, ordinary.used());
            window.withFullTasks(() -> assertTrue(job.tasks.isEmpty()));
        }
        assertTrue(job.full.isEmpty());
        assertNull(window.candidates().next());
    }

    @Test
    void reentrantReadsAndExceptionsRestoreMapIdentityAndOnlyDebitAcceptedCrafts() {
        var job = new Job();
        var a = job.add(active, Long.MAX_VALUE);
        var other = job.add(consumer, 17);
        var realA = job.full.get(a);
        var realOther = job.full.get(other);
        var window = new NativeCycleTaskWindow(job, runtime(step(active, 9)));
        var attempt = window.open(a, 5);
        var providerFailure = new IllegalStateException("provider");
        assertSame(providerFailure, assertThrows(IllegalStateException.class, () -> {
            try (attempt) {
                var projection = job.tasks;
                assertNotSame(job.full, projection);
                var nativeQuota = (Progress) projection.get(a);
                assertNotSame(realA, nativeQuota);
                assertEquals(5, nativeQuota.value);
                nativeQuota.value -= 2;
                assertEquals(2, attempt.used());
                assertEquals(Long.MAX_VALUE, realA.value, "an existing reference never sees the quota");
                assertSame(job.full, window.fullTasks());
                assertEquals(Long.MAX_VALUE - 2, realA.value);
                nativeQuota.value--;
                var saveFailure = new IllegalArgumentException("save");
                assertSame(saveFailure, assertThrows(IllegalArgumentException.class, () -> window.withFullTasks(() -> {
                    assertSame(job.full, job.tasks);
                    assertSame(realOther, job.tasks.get(other));
                    assertEquals(Long.MAX_VALUE - 3, realA.value);
                    window.withFullTasks(() -> assertSame(job.full, job.tasks));
                    throw saveFailure;
                })));
                assertSame(projection, job.tasks);
                throw providerFailure;
            }
        }));
        assertSame(job.full, job.tasks);
        assertSame(realA, job.full.get(a));
        assertEquals(Long.MAX_VALUE - 3, realA.value);
        assertEquals(17, realOther.value);
        assertEquals(3, attempt.used());
        try (var noRoom = window.open(a, 0)) {
            assertEquals(0, noRoom.quota());
            assertTrue(job.tasks.isEmpty());
            assertEquals(0, noRoom.used());
            attempt.close(); // A stale handle must not close or debit the next projection.
            assertNotSame(job.full, job.tasks);
            assertEquals(3, attempt.used());
        }
        assertSame(job.full, job.tasks);
        assertEquals(Long.MAX_VALUE - 3, realA.value);
    }

    @Test
    void aBatcherCanRollBackItsCounterAfterAReentrantReadWithoutLosingTheTask() {
        var job = new Job();
        var a = job.add(active, 2);
        var real = job.full.get(a);
        var window = new NativeCycleTaskWindow(job, runtime(step(active, 2)));
        try (var rejected = window.open(a, 2)) {
            var counter = (Progress) job.tasks.get(a);
            counter.value = 0;
            assertFalse(window.fullTasks().containsKey(a));
            counter.value = 2;
            assertEquals(0, rejected.used());
        }
        assertSame(job.full, job.tasks);
        assertSame(real, job.full.get(a));
        assertEquals(2, real.value);
        assertSame(a, window.candidates().next());
    }

    @Test
    void rejectsOutOfQuotaDebitsEvenWhenTheBatcherRemovesItsEntry() {
        var job = new Job();
        var a = job.add(active, 10);
        var runtime = runtime(step(active, 2), step(future, 1), step(active, 8));
        var window = new NativeCycleTaskWindow(job, runtime);
        for (boolean remove : List.of(false, true)) {
            for (long invalid : new long[] { -1, 3 }) {
                var attempt = window.open(a, Long.MAX_VALUE);
                assertEquals(2, attempt.quota());
                var counter = (ExecutingCraftingTaskProgressAccessor) job.tasks.get(a);
                counter.appliedenhancements$setValue(invalid);
                if (remove) job.tasks.remove(a);
                assertThrows(IllegalStateException.class, attempt::close);
                assertThrows(IllegalStateException.class, attempt::used);
                assertSame(job.full, job.tasks);
                assertEquals(10, job.full.get(a).value, "do not charge a later occurrence for an invalid debit");
            }
        }
    }

    @Test
    void blockedOrdinaryWorkRotatesWithBoundedProbesAndNoDuplicatesAfterTheReturnBarrier() {
        var job = new Job();
        var ordinary = new ArrayList<Pattern>();
        for (int i = 0; i < 300; i++) ordinary.add(job.add(consumer, 10));
        var runtime = runtime(step(active, 1));
        runtime.patternDispatched(active, 1);
        var window = new NativeCycleTaskWindow(job, runtime);
        assertNull(window.candidates().next());
        runtime.recordReturned(seed, 1);
        var visited = new HashSet<IPatternDetails>();
        while (visited.size() < ordinary.size()) {
            int before = visited.size();
            var pass = window.candidates();
            var once = new HashSet<IPatternDetails>();
            for (var pattern = pass.next(); pattern != null; pattern = pass.next()) {
                assertTrue(once.add(pattern), "scheduled twice in one pass");
                visited.add(pattern);
            }
            assertTrue(visited.size() > before, "a blocked chunk cannot starve the remainder");
            assertTrue(once.size() < ordinary.size(), "a stalled pass must not scan the entire ordinary job");
        }
        var a = window.candidates().next();
        try (var accepted = window.open(a, 1)) {
            job.tasks.remove(a);
            assertEquals(1, accepted.used());
        }
        assertNotSame(a, window.candidates().next(), "a high-count ordinary task must not monopolize the CPU");
    }

    private static AelisCycleExecutionPlan.Step step(AEKey definition, long count) {
        return new AelisCycleExecutionPlan.Step(definition, count, Map.of(), Set.of());
    }

    private static AelisCycleRuntimeController runtime(AelisCycleExecutionPlan.Step... steps) {
        var outputs = new HashMap<AEKey, Map<AEKey, Long>>();
        for (var step : steps) outputs.put(step.patternDefinition(), Map.of(seed, 1L));
        return AelisCycleRuntimeController.withCyclePhase(new AelisCycleExecutionPlan(List.of(steps),
                Map.of(seed, 1L), Set.of(seed), AelisCycleSeedPolicy.PRESERVE_MINIMUM,
                new AelisCycleExecutionPlan.Phase(Set.of(prerequisite), outputs)));
    }

    private static final class Pattern implements IPatternDetails {
        private final AEItemKey definition;
        private boolean allowDefinitionRead = true;
        Pattern(AEItemKey definition) { this.definition = definition; }
        @Override public AEItemKey getDefinition() { assertTrue(allowDefinitionRead); return definition; }
        @Override public IInput[] getInputs() { throw new AssertionError("Task indexing does not need inputs"); }
        @Override public List<GenericStack> getOutputs() { throw new AssertionError("Task indexing does not need outputs"); }
    }

    private static final class Progress implements ExecutingCraftingTaskProgressAccessor {
        private long value;
        @Override public long appliedenhancements$getValue() { return value; }
        @Override public void appliedenhancements$setValue(long value) { this.value = value; }
    }

    private static final class Job implements ExecutingCraftingJobCycleAccessor {
        private final Map<IPatternDetails, Progress> full = new LinkedHashMap<>();
        private Map<IPatternDetails, ?> tasks = full;
        private Pattern add(AEItemKey definition, long count) {
            var pattern = new Pattern(definition);
            var progress = new Progress();
            progress.value = count;
            full.put(pattern, progress);
            return pattern;
        }
        @Override public Map<IPatternDetails, ?> appliedenhancements$getTasks() { return tasks; }
        @Override public void appliedenhancements$setTasks(Map<IPatternDetails, ?> tasks) { this.tasks = tasks; }
        @Override public ListCraftingInventory appliedenhancements$getWaitingFor() { throw new AssertionError(); }
        @Override public GenericStack appliedenhancements$getFinalOutput() { throw new AssertionError(); }
        @Override public long appliedenhancements$getRemainingAmount() { throw new AssertionError(); }
        @Override public ElapsedTimeTracker appliedenhancements$getTimeTracker() { throw new AssertionError(); }
    }
}
