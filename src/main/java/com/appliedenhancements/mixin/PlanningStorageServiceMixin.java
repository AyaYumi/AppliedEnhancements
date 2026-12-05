package com.appliedenhancements.mixin;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.me.service.StorageService;
import com.appliedenhancements.storage.PlanningInventoryIndex;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = StorageService.class, remap = false)
public abstract class PlanningStorageServiceMixin implements PlanningInventoryIndex.Source {
    @Shadow @Final private KeyCounter cachedAvailableStacks;
    @Unique private PlanningInventoryIndex aelis$index;
    @Unique private boolean aelis$refreshing;

    @Override
    public synchronized @Nullable PlanningInventoryIndex.Snapshot aelis$planningSnapshot(KeyCounter cached) {
        // A storage watcher may start a job from inside a partially delivered batch of notifications.
        if (aelis$refreshing || cached != cachedAvailableStacks) return null;
        if (aelis$index == null) aelis$index = new PlanningInventoryIndex(cached);
        return aelis$index.snapshot();
    }

    @WrapMethod(method = "updateCachedStacks")
    private void aelis$refreshPlanningStock(Operation<Void> original) {
        synchronized (this) {
            boolean previous = aelis$refreshing;
            aelis$refreshing = true;
            try {
                original.call();
            } catch (RuntimeException | Error failure) {
                aelis$index = null;
                throw failure;
            } finally {
                aelis$refreshing = previous;
            }
        }
    }

    @Inject(method = "postWatcherUpdate", at = @At("HEAD"))
    private void aelis$stockChanged(AEKey key, long amount, CallbackInfo ci) {
        if (aelis$index != null) aelis$index.update(key, amount);
    }
}
