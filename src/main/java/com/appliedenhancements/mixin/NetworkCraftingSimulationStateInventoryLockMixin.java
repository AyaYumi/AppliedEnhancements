package com.appliedenhancements.mixin;

import appeng.api.networking.security.IActionSource;
import appeng.api.networking.storage.IStorageService;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.inv.NetworkCraftingSimulationState;
import com.appliedenhancements.config.PlannerIntegration;
import com.appliedenhancements.runtime.ManualCraftingInventoryLock;
import java.util.ArrayList;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Makes new calculations treat ingredients reserved by confirmation menus as unavailable. */
@Mixin(value = NetworkCraftingSimulationState.class, remap = false)
public abstract class NetworkCraftingSimulationStateInventoryLockMixin {
    @Shadow
    @Final
    private KeyCounter list;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void appliedenhancements$subtractReservedInventory(
            IStorageService storage,
            IActionSource source,
            CallbackInfo callback) {
        if (!PlannerIntegration.enabled() && com.appliedenhancements.runtime.ExactRequestScope.current() == null) return;
        var infinite = (com.appliedenhancements.storage.InfinitePlanningInventory) this;
        var sentinelKeys = new ArrayList<AEKey>();
        for (var entry : this.list) {
            if (entry.getLongValue() == Long.MAX_VALUE) {
                sentinelKeys.add(entry.getKey());
            }
        }
        infinite.appliedenhancements$infiniteKeys().addAll(
                com.appliedenhancements.storage.InfiniteStorageSupport.snapshot(
                        storage.getInventory(), source, sentinelKeys));
        com.appliedenhancements.storage.InfiniteStorageSupport.reconcilePlanningSnapshot(
                this.list, storage.getInventory(), source, infinite.appliedenhancements$infiniteKeys());
        ManualCraftingInventoryLock.subtractReservations(
                storage.getInventory(), this.list);
    }
}
