package com.appliedenhancements.mixin;

import appeng.api.networking.security.IActionSource;
import appeng.api.networking.storage.IStorageService;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.inv.NetworkCraftingSimulationState;
import com.appliedenhancements.Config;
import com.appliedenhancements.config.PlannerIntegration;
import com.appliedenhancements.runtime.ExactRequestScope;
import com.appliedenhancements.runtime.ManualCraftingInventoryLock;
import com.appliedenhancements.storage.InfinitePlanningInventory;
import com.appliedenhancements.storage.InfiniteStorageSupport;
import com.appliedenhancements.storage.PlanningInventoryIndex;
import com.google.common.collect.Iterables;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import java.util.Collections;
import java.util.Iterator;
import java.util.Map;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Makes new calculations treat ingredients reserved by confirmation menus as unavailable. */
@Mixin(value = NetworkCraftingSimulationState.class, remap = false)
public abstract class NetworkCraftingSimulationStateInventoryLockMixin {
    @Shadow
    @Final
    private KeyCounter list;
    @Unique private PlanningInventoryIndex.Snapshot aelis$stock;
    @Unique private Map<AEKey, Long> aelis$reserved;
    @Unique private boolean aelis$reconciledSentinels;

    // Only AE2's non-player constructor branch enumerates the cached KeyCounter here.
    @WrapOperation(method = "<init>", at = @At(value = "INVOKE",
            target = "Lappeng/api/stacks/KeyCounter;iterator()Ljava/util/Iterator;"))
    private Iterator<Object2LongMap.Entry<AEKey>> aelis$captureMachineStock(KeyCounter cached,
            Operation<Iterator<Object2LongMap.Entry<AEKey>>> original,
            @Local(argsOnly = true) IStorageService storage, @Local(argsOnly = true) IActionSource source) {
        if (source != null && source.player().isEmpty() && !appeng.core.AEConfig.instance().isCraftingSimulatedExtraction()
                && PlannerIntegration.inAelisCalculation() && storage instanceof PlanningInventoryIndex.Source index) {
            aelis$stock = index.aelis$planningSnapshot(cached);
            if (aelis$stock != null) return Collections.emptyIterator();
        }
        return original.call(cached);
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void appliedenhancements$subtractReservedInventory(
            IStorageService storage,
            IActionSource source,
            CallbackInfo callback) {
        if (!PlannerIntegration.planningEnabled() && ExactRequestScope.current() == null) return;
        var inventory = storage.getInventory();
        var infinite = (InfinitePlanningInventory) this;
        if (aelis$stock != null) {
            aelis$reconciledSentinels = Config.ENABLE_INFINITE_STORAGE_LIMIT_BYPASS.get();
            if (aelis$reconciledSentinels && !aelis$stock.sentinels().isEmpty()) {
                // Only these entries need live, source-aware probes. Keep them on the server thread.
                for (var key : aelis$stock.sentinels()) list.set(key, Long.MAX_VALUE);
                InfiniteStorageSupport.capturePlanningSnapshot(list, inventory, source, infinite.appliedenhancements$infiniteKeys());
            }
            aelis$reserved = ManualCraftingInventoryLock.snapshotReservations(inventory);
            return;
        }
        InfiniteStorageSupport.capturePlanningSnapshot(list, inventory, source, infinite.appliedenhancements$infiniteKeys());
        ManualCraftingInventoryLock.subtractReservations(inventory, list);
    }

    @Unique
    private long aelis$available(AEKey key, long amount) {
        if (amount == Long.MAX_VALUE && aelis$reconciledSentinels) amount = list.get(key);
        return Math.max(0L, amount - aelis$reserved.getOrDefault(key, 0L));
    }

    @Inject(method = "simulateExtractParent", at = @At("HEAD"), cancellable = true)
    private void aelis$readStock(AEKey key, long limit, CallbackInfoReturnable<Long> ci) {
        if (aelis$stock != null) ci.setReturnValue(Math.min(limit, aelis$available(key, aelis$stock.amount(key))));
    }

    @Inject(method = "findFuzzyParent", at = @At("HEAD"), cancellable = true)
    private void aelis$readVariants(AEKey key, CallbackInfoReturnable<Iterable<AEKey>> ci) {
        if (aelis$stock != null) {
            var visible = Iterables.filter(aelis$stock.variants(key),
                    entry -> aelis$available(entry.getKey(), entry.getLongValue()) > 0);
            ci.setReturnValue(Iterables.transform(visible, Map.Entry::getKey));
        }
    }
}
