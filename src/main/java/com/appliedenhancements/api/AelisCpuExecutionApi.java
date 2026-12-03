package com.appliedenhancements.api;

import appeng.api.networking.crafting.ICraftingCPU;
import appeng.me.cluster.implementations.CraftingCPUCluster;

/** Stable dispatch ownership query for CPU selection and submission. @since 1.2.0 */
public final class AelisCpuExecutionApi {
    private AelisCpuExecutionApi() {}

    /** Queries idle and active CPUs without submitting or modifying a job. */
    public static boolean ownsExecution(ICraftingCPU cpu) {
        if (cpu instanceof AelisCpuExecutionOwner owner && owner.aelis$ownsExecution()) return true;
        return cpu instanceof CraftingCPUCluster cluster
                && cluster.craftingLogic instanceof AelisCpuExecutionOwner owner
                && owner.aelis$ownsExecution();
    }
}
