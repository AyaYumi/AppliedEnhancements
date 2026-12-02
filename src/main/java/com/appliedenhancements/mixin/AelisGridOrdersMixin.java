package com.appliedenhancements.mixin;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.*;
import appeng.api.networking.security.IActionSource;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import appeng.me.service.CraftingService;
import com.appliedenhancements.runtime.AelisGridOrders;
import com.google.common.collect.ImmutableSet;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.Set;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = CraftingService.class, remap = false, priority = 2000)
public abstract class AelisGridOrdersMixin {
    @Shadow @Final private IGrid grid;
    @Shadow @Final private Set<CraftingCPUCluster> craftingCPUClusters;
    @Unique private AelisGridOrders appliedenhancements$orders;
    @Unique private AelisGridOrders appliedenhancements$orders() {
        if (appliedenhancements$orders == null) appliedenhancements$orders = new AelisGridOrders(grid,(CraftingService)(Object)this);
        return appliedenhancements$orders;
    }
    @WrapMethod(method = "submitJob")
    private ICraftingSubmitResult appliedenhancements$submit(ICraftingPlan plan, ICraftingRequester requester,
            ICraftingCPU target, boolean fast, IActionSource src, Operation<ICraftingSubmitResult> original) {
        var result = appliedenhancements$orders().submit(plan,requester,target,src,
                (lease,holder) -> original.call(lease,holder,target,fast,src));
        return result != null ? result : original.call(plan,requester,target,fast,src);
    }
    @ModifyReturnValue(method = "getCpus", at = @At("RETURN"))
    private ImmutableSet<ICraftingCPU> appliedenhancements$workers(ImmutableSet<ICraftingCPU> physical) {
        return appliedenhancements$orders == null ? physical : appliedenhancements$orders.visible(physical);
    }
    @ModifyReturnValue(method = "hasCpu", at = @At("RETURN"))
    private boolean appliedenhancements$hasWorker(boolean present, ICraftingCPU cpu) {
        return present || appliedenhancements$orders != null && appliedenhancements$orders.contains(cpu);
    }
    @Inject(method = "onServerEndTick", at = @At(value = "INVOKE", target = "Ljava/util/Map;values()Ljava/util/Collection;", ordinal = 0))
    private void appliedenhancements$restoreBeforeLinksAndDispatch(CallbackInfo ci) {
        appliedenhancements$orders().reconcile(craftingCPUClusters);
    }
    @Inject(method = "removeNode", at = @At("HEAD"))
    private void appliedenhancements$detachLastNode(IGridNode node, CallbackInfo ci) {
        if (appliedenhancements$orders != null && grid.size() == 1) appliedenhancements$orders.detach(craftingCPUClusters);
    }
}
