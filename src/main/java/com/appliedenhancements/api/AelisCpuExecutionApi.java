package com.appliedenhancements.api;

import appeng.api.networking.crafting.ICraftingCPU;
import appeng.me.cluster.implementations.CraftingCPUCluster;

/** Stable dispatch ownership query for CPU selection and submission. @since 1.2.0 */
public final class AelisCpuExecutionApi {
    private AelisCpuExecutionApi() {}

    /** Virtual completions are recorded by Data Energistics inside AE2's native single-push loop. */
    public static boolean needsNativeCompletion(appeng.api.crafting.IPatternDetails pattern) {
        return com.appliedenhancements.runtime.NativeAelisBatchDispatch.hasVirtualOutputs(pattern);
    }

    /** Queries idle and active CPUs without submitting or modifying a job. */
    public static boolean ownsExecution(ICraftingCPU cpu) {
        if (cpu instanceof AelisCpuExecutionOwner owner && owner.aelis$ownsExecution()) return true;
        return cpu instanceof CraftingCPUCluster cluster
                && cluster.craftingLogic instanceof AelisCpuExecutionOwner owner
                && owner.aelis$ownsExecution();
    }
}
