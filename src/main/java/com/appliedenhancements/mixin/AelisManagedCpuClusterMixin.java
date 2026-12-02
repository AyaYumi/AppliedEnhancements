package com.appliedenhancements.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.appliedenhancements.runtime.AelisManagedCpu;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import appeng.api.config.CpuSelectionMode;
import appeng.api.networking.IGridNode;
import appeng.api.networking.security.IActionSource;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;

@Mixin(value = CraftingCPUCluster.class, remap = false)
public abstract class AelisManagedCpuClusterMixin implements AelisManagedCpu.Access {
    @Unique private AelisManagedCpu appliedenhancements$binding;

    @Override
    public AelisManagedCpu appliedenhancements$managedBinding() {
        return appliedenhancements$binding;
    }

    @Override
    public void appliedenhancements$bindManagedCpu(AelisManagedCpu binding) {
        appliedenhancements$binding = binding;
    }

    // Vanilla getGrid() and isActive() already follow getNode(). The order service separately
    // requires a live host lease to tick; an active grid alone does not authorize execution.
    @ModifyReturnValue(method = "getNode", at = @At("RETURN"))
    private IGridNode appliedenhancements$orderNode(IGridNode original) {
        return appliedenhancements$binding != null ? appliedenhancements$binding.node() : original;
    }

    @WrapMethod(method = "getLevel")
    private Level appliedenhancements$orderLevel(Operation<Level> original) {
        return appliedenhancements$binding != null ? appliedenhancements$binding.level() : original.call();
    }

    @WrapMethod(method = "getSrc")
    private IActionSource appliedenhancements$orderSource(Operation<IActionSource> original) {
        return appliedenhancements$binding != null ? appliedenhancements$binding.source() : original.call();
    }

    @WrapMethod(method = "markDirty")
    private void appliedenhancements$markOrderDirty(Operation<Void> original) {
        if (appliedenhancements$binding != null) {
            appliedenhancements$binding.markDirty();
        } else {
            original.call();
        }
    }

    @ModifyReturnValue(method = "getAvailableStorage", at = @At("RETURN"))
    private long appliedenhancements$orderCapacity(long original) {
        return appliedenhancements$binding != null ? appliedenhancements$binding.host().getAvailableStorage() : original;
    }

    @ModifyReturnValue(method = "getCoProcessors", at = @At("RETURN"))
    private int appliedenhancements$orderCoProcessors(int original) {
        return appliedenhancements$binding != null ? appliedenhancements$binding.host().getCoProcessors() : original;
    }

    @ModifyReturnValue(method = "getName", at = @At("RETURN"))
    private Component appliedenhancements$orderName(Component original) {
        return appliedenhancements$binding != null ? appliedenhancements$binding.host().getName() : original;
    }

    @ModifyReturnValue(method = "canBeAutoSelectedFor", at = @At("RETURN"))
    private boolean appliedenhancements$neverSelectWorker(boolean original) {
        return appliedenhancements$binding == null && original;
    }

    @ModifyReturnValue(method = "getSelectionMode", at = @At("RETURN"))
    private CpuSelectionMode appliedenhancements$orderSelection(CpuSelectionMode original) {
        return appliedenhancements$binding != null ? appliedenhancements$binding.host().getSelectionMode() : original;
    }
}
