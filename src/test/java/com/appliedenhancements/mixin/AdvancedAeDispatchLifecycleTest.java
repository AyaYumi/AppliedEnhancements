package com.appliedenhancements.mixin;

import static org.junit.jupiter.api.Assertions.*;

import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.crafting.ICraftingSubmitResult;
import appeng.api.networking.energy.IEnergyService;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.crafting.execution.CraftingSubmitResult;
import appeng.crafting.inv.ListCraftingInventory;
import appeng.me.service.CraftingService;
import com.appliedenhancements.api.AelisCycleExecutionPlan;
import com.appliedenhancements.api.AelisCycleSeedPolicy;
import com.appliedenhancements.api.AelisExactCraftingCpu;
import com.appliedenhancements.runtime.AelisCycleDispatchScope;
import com.appliedenhancements.runtime.AelisJobBatchDispatch;
import com.appliedenhancements.test.TestAEKey;
import com.github.appliedenhancements.integration.ae2.AelisCalculationPath;
import com.github.appliedenhancements.integration.ae2.AelisCalculationPathCarrier;
import com.github.appliedenhancements.integration.ae2.AelisCycleExecutionPlanCarrier;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.math.BigInteger;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Exercises the quantum CPU lifecycle hooks without loading an optional mod or its provider API. */
@Tag("integration-enabled")
class AdvancedAeDispatchLifecycleTest {
    @Test void acceptedOriginSurvivesReloadButNotFailureFinishOrAnotherJob() {
        var host = new Host();
        var saved = new CompoundTag();
        host.submit(plan(AelisCalculationPath.AELIS, null), CraftingSubmitResult.successful(null));
        host.submit(plan(AelisCalculationPath.AE2_NATIVE, null), CraftingSubmitResult.CPU_BUSY);
        host.save(saved);
        assertTrue(saved.getBoolean(AelisJobBatchDispatch.JOB_TAG));

        var restored = new Host();
        restored.load(saved);
        var next = new CompoundTag();
        restored.save(next);
        assertTrue(next.getBoolean(AelisJobBatchDispatch.JOB_TAG));
        restored.finish(true);
        restored.save(next);
        assertFalse(next.contains(AelisJobBatchDispatch.JOB_TAG));

        host.submit(plan(AelisCalculationPath.AE2_FALLBACK, null), CraftingSubmitResult.successful(null));
        host.save(saved);
        assertTrue(saved.contains(AelisJobBatchDispatch.JOB_TAG)); // Explicitly not a legacy job to recover.
        assertFalse(saved.getBoolean(AelisJobBatchDispatch.JOB_TAG));
    }

    @Test void synchronousFinalReturnWaitsForAccountingAndDoesNotFinishASuspendedJobOnReload() throws Exception {
        var host = new Host();
        host.submit(plan(AelisCalculationPath.AELIS, null), CraftingSubmitResult.successful(null));
        var batch = AdvancedAeCraftingCycleMixin.class.getDeclaredField("appliedenhancements$batchLink");
        batch.setAccessible(true);
        batch.set(host, host.getLastLink()); // Inside the provider callback, before the host debit.
        host.finish(true);
        assertTrue(host.hasJob());
        batch.set(host, null);
        host.setJobSuspended(true); // Dispatch fault after ownership.
        var saved = new CompoundTag();
        host.save(saved);

        var restored = new Host();
        restored.setJobSuspended(true);
        restored.load(saved);
        restored.finish(true);
        assertTrue(restored.hasJob());
        restored.setJobSuspended(false);
        restored.finish(true);
        assertFalse(restored.hasJob());
        host.cancel();
        assertFalse(host.hasJob());
    }

    @Test void declinedAcyclicBatchKeepsTheFullTickChainAndItsNormalCompletion() {
        var host = new Host();
        host.submit(plan(AelisCalculationPath.AELIS, null), CraftingSubmitResult.successful(null));
        host.finishInHostPass = true;
        int[] calls = {0};
        Operation<Integer> fallback = args -> {
            assertSame(host, args[0]);
            assertTrue(AelisCycleDispatchScope.usesStandardWorkLoop(host.job, host.getInventory()));
            assertFalse(AelisCycleDispatchScope.usesStandardWorkLoop(new Object(), host.getInventory()));
            calls[0]++;
            return host.executeCrafting((int) args[1], null, null, null);
        };
        // Enter the real standard pass with no provider bridge, so it must decline the batch.
        assertEquals(1, host.hook("runPass", 1, null, null, null, fallback, true, true));
        assertEquals(1, calls[0]);
        assertEquals(1, host.hostPasses);
        assertFalse(host.hasJob());
    }

    @Test void protectedFallbackGetsOneGuardedHostPassButNeverReplacesAnExclusiveDispatcher() {
        var host = new Host();
        var definition = new TestAEKey("quantum_step");
        var cycle = new AelisCycleExecutionPlan(List.of(new AelisCycleExecutionPlan.Step(definition, 3, Map.of(), Set.of())),
                Map.of(), Set.of(), AelisCycleSeedPolicy.MAX_THROUGHPUT,
                new AelisCycleExecutionPlan.Phase(Set.of(), Map.of(definition, Map.of())));
        host.submit(plan(AelisCalculationPath.EXTERNAL, cycle), CraftingSubmitResult.successful(null));
        Operation<Integer> accelerator = arguments -> 7;
        assertEquals(0, host.appliedenhancements$dispatchTick(0, null, null, null, accelerator));
        assertEquals(1, host.appliedenhancements$dispatchTick(1, null, null, null, accelerator));
        assertEquals(1, host.hostPasses);
        host.exactRemaining = BigInteger.TEN;
        assertEquals(7, host.appliedenhancements$dispatchTick(7, null, null, null, accelerator));
        assertEquals(1, host.hostPasses);
        host.finish(true);
        assertFalse(host.hasJob(), "the external ledger also owns successful completion");
    }

    private static ICraftingPlan plan(AelisCalculationPath origin, AelisCycleExecutionPlan cycle) {
        return (ICraftingPlan) Proxy.newProxyInstance(ICraftingPlan.class.getClassLoader(),
                new Class<?>[]{ICraftingPlan.class, AelisCalculationPathCarrier.class, AelisCycleExecutionPlanCarrier.class},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "molecularmanipulator$getCalculationPath" -> origin;
                    case "appliedenhancements$getCycleExecutionPlan" -> cycle;
                    default -> throw new AssertionError(method);
                });
    }

    private static final class Host extends AdvancedAeCraftingCycleMixin implements AelisExactCraftingCpu {
        Object job = new Object();
        final ListCraftingInventory stock = new ListCraftingInventory(key -> {});
        ICraftingLink link = (ICraftingLink) Proxy.newProxyInstance(ICraftingLink.class.getClassLoader(),
                new Class<?>[]{ICraftingLink.class}, (instance, method, arguments) -> switch (method.getName()) {
                    case "getCraftingID" -> new UUID(4, 8);
                    case "isCanceled" -> false;
                    default -> throw new AssertionError(method);
                });
        boolean suspended;
        boolean finishInHostPass;
        int hostPasses;
        BigInteger exactRemaining;

        void submit(ICraftingPlan plan, ICraftingSubmitResult result) {
            hook("startCycle", null, plan, null, null, new CallbackInfoReturnable<>("trySubmitJob", false, result));
        }
        void save(CompoundTag data) { hook("saveCycle", data, null, null); }
        void load(CompoundTag data) { hook("loadCycle", data, null, null); }
        void finish(boolean success) {
            hook("awaitCycleReturns", success, (Operation<Void>) args -> {
                job = null;
                link = null;
                hook("finishCycle", success, null);
                return null;
            });
        }
        @Override public int executeCrafting(int max, CraftingService service, IEnergyService energy, Level level) {
            return (int) hook("withCycleScope", max, service, energy, level, (Operation<Integer>) args -> {
                hostPasses++;
                assertEquals(0, appliedenhancements$dispatchTick(1, service, energy, level, nested -> fail("reentrant dispatch")));
                if (finishInHostPass) finish(true);
                return 1;
            });
        }
        @Override public boolean hasJob() { return link != null; }
        @Override public ICraftingLink getLastLink() { return link; }
        @Override public boolean isJobSuspended() { return suspended; }
        @Override public void setJobSuspended(boolean value) { suspended = value; }
        @Override public void cancel() { finish(false); }
        @Override public BigInteger aelis$getRemainingOutput() { return exactRemaining; }
        @Override public ListCraftingInventory getInventory() { return stock; }
        @Override public GenericStack getFinalJobOutput() { return null; }
        @Override public long getWaitingFor(AEKey key) { return 0; }

        private Object hook(String name, Object... args) {
            var method = Arrays.stream(AdvancedAeCraftingCycleMixin.class.getDeclaredMethods())
                    .filter(m -> m.getName().equals("appliedenhancements$" + name)).findFirst().orElseThrow();
            try {
                method.setAccessible(true);
                return method.invoke(this, args);
            } catch (InvocationTargetException failure) {
                throw new AssertionError(failure.getCause());
            } catch (ReflectiveOperationException failure) {
                throw new AssertionError(failure);
            }
        }
    }
}
