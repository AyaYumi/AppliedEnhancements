package com.appliedenhancements.runtime;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.networking.energy.IEnergyService;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.inv.ICraftingInventory;
import com.appliedenhancements.api.AelisCpuBatchExecutor;
import com.appliedenhancements.api.AelisCpuExecutionOwner;
import com.appliedenhancements.api.AelisCpuExecutionApi;
import com.appliedenhancements.api.AelisCycleRuntimeController;
import com.appliedenhancements.api.AelisExactCraftingCpu;
import com.github.appliedenhancements.integration.ae2.AelisCalculationPath;
import com.github.appliedenhancements.integration.ae2.AelisCalculationPathCarrier;
import com.github.appliedenhancements.integration.ae2.AelisCycleExecutionPlanCarrier;
import com.github.appliedenhancements.integration.ae2.AelisScaledPattern;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.UUID;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/** Dispatch policy belongs to the accepted job, not to the controller that requested the calculation. */
public final class AelisJobBatchDispatch {
    public static final String JOB_TAG = "appliedenhancementsAelisJob";
    public static final String SUSPENDED_TAG = "aelisDispatchSuspended";

    private AelisJobBatchDispatch() {}

    public static boolean planned(ICraftingPlan plan) {
        return plan instanceof AelisCalculationPathCarrier path
                && path.molecularmanipulator$getCalculationPath() == AelisCalculationPath.AELIS
                || plan instanceof AelisCycleExecutionPlanCarrier legacy && legacy.appliedenhancements$getCycleExecutionPlan() != null;
    }

    public static boolean available() { return NeoEcoParallelBatch.api() != null; }

    /** Includes ownership declared by the CPU wrapper itself. */
    public static boolean externallyOwned(ICraftingCPU cpu, Object logic) {
        return AelisCpuExecutionApi.ownsExecution(cpu) || externallyOwned(logic);
    }

    /** An independent exact ledger cannot be debited through the host's projected long task map. */
    public static boolean externallyOwned(Object logic) {
        if (logic instanceof AelisCpuExecutionOwner owner && owner.aelis$ownsExecution()) return true;
        if (logic instanceof AelisExactCraftingCpu exact && exact.aelis$getRemainingOutput() != null) return true;
        try {
            return Owners.OMNI != null && Owners.OMNI.type().parameterType(0).isInstance(logic)
                    && (boolean) Owners.OMNI.invoke(logic)
                    || Owners.ECO != null && (boolean) Owners.ECO.invokeExact(logic);
        } catch (Throwable failure) {
            if (failure instanceof Error error && !(error instanceof LinkageError)) throw error;
            AelisPlanningLog.warning("aelis_batch_owner", "Could not verify exclusive CPU dispatch ownership", failure);
            return true;
        }
    }

    private static final class Owners {
        static final MethodHandle OMNI = resolve("com.atir.molecularmanipulator.api.crafting.IOmniCraftingCpu", true);
        static final MethodHandle ECO = resolve("cn.dancingsnow.neoecoae.api.me.ECOExternalCrafting", false);

        private static MethodHandle resolve(String name, boolean instance) {
            try {
                var type = Class.forName(name, false, Owners.class.getClassLoader());
                var lookup = MethodHandles.publicLookup();
                return instance ? lookup.findVirtual(type, "isOmniMaterialAllocator", MethodType.methodType(boolean.class))
                        : lookup.findStatic(type, "ownsDispatch", MethodType.methodType(boolean.class, Object.class));
            } catch (ClassNotFoundException absent) {
                return null;
            } catch (ReflectiveOperationException | LinkageError incompatible) {
                AelisPlanningLog.warning("aelis_batch_owner_api", "Could not bind dispatch ownership API: {}", name, incompatible);
                return MethodHandles.dropArguments(MethodHandles.constant(boolean.class, true), 0, Object.class);
            }
        }
    }

    /** A positive return is one accepted provider push and that many debited recipe executions. */
    public static long tryPattern(@Nullable AelisCycleRuntimeController runtime, IPatternDetails pattern,
            ICraftingInventory stock, KeyCounter waiting, long taskRemaining, Iterable<ICraftingProvider> providers,
            UUID jobId, IEnergyService energy, Level level, AelisCpuBatchExecutor.Accounting accounting) {
        var api = NeoEcoParallelBatch.api();
        // A smart-doubling wrapper describes a different unit of work; don't turn its long projection
        // into an independent ordinary batch or infer capacity from its advertised multiplier.
        if (api == null || taskRemaining < 2 || pattern instanceof AelisScaledPattern
                || SmartDoublingPatternAccess.isExternallyManaged(pattern)) return 0;
        for (var published : providers) {
            var provider = AelisSmartCycleBatchProvider.registeredProvider(published);
            if (provider.isBusy()) continue;
            var endpoint = api.find(provider);
            // The first non-busy provider retains its normal single-craft chance, even if a later
            // provider could take a bigger batch. A blocking provider is not necessarily busy.
            if (endpoint == null || api.isBlocking(provider)) return 0;
            long bound = Math.min(taskRemaining, api.available(endpoint));
            if (bound < 2) return 0;
            return AelisCpuBatchExecutor.tryDispatch(runtime, pattern, stock, waiting, level, bound, energy,
                    (details, inputs, count, own) -> api.push(endpoint, details, inputs, count, jobId, own), accounting);
        }
        return 0;
    }
}
