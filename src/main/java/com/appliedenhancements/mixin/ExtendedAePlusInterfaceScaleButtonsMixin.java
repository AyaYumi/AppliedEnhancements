package com.appliedenhancements.mixin;

import appeng.client.gui.AEBaseScreen;
import com.appliedenhancements.devices.client.EnhancedInterfaceScreen;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = AEBaseScreen.class, remap = false, priority = 900)
abstract class ExtendedAePlusInterfaceScaleButtonsMixin {
    @Dynamic("ExtendedAE-Plus adds this check for its interface scale buttons.")
    @ModifyReturnValue(method = "eap$isSupportedInterfaceScreen()Z", at = @At("RETURN"), require = 0, expect = 0)
    private boolean appliedenhancements$showInterfaceScaleButtons(boolean supported) {
        return supported && !((Object) this instanceof EnhancedInterfaceScreen);
    }
}
