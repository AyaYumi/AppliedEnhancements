package com.appliedenhancements.mixin;

import appeng.api.networking.ticking.IGridTickable;
import appeng.me.service.helpers.TickTracker;
import com.appliedenhancements.devices.TransferTicker;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(value = TickTracker.class, remap = false)
abstract class EnhancedDeviceTickTrackerMixin {
    @Shadow @Final private IGridTickable gt;

    @ModifyVariable(method = "setCurrentRate", at = @At("HEAD"), argsOnly = true)
    private int appliedenhancements$deviceInterval(int nativeInterval) {
        return gt instanceof TransferTicker ticker ? ticker.nextInterval() : nativeInterval;
    }
}
