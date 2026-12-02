package com.appliedenhancements.mixin;

import appeng.api.networking.energy.IEnergyService;
import appeng.crafting.inv.ListCraftingInventory;
import appeng.me.service.CraftingService;
import com.appliedenhancements.runtime.AelisCycleDispatchScope;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** NeoECOAE 21.3's job-based AdvancedAE fast path must not bypass guarded dispatch. */
@Pseudo
@Mixin(targets = "cn.dancingsnow.neoecoae.grid.crafting.execution.external.ECOExternalCpuFastPath", remap = false)
public abstract class EcoExternalCpuDispatchMixin {
    @Inject(method = "execute(Ljava/lang/Object;Lappeng/crafting/inv/ListCraftingInventory;ILappeng/me/service/CraftingService;Lappeng/api/networking/energy/IEnergyService;Lnet/minecraft/world/level/Level;)I", at = @At("HEAD"), cancellable = true)
    private void appliedenhancements$deferOrderedDispatch(Object job, ListCraftingInventory inventory,
            int maxPatterns, CraftingService crafting, IEnergyService energy, Level level,
            CallbackInfoReturnable<Integer> callback) {
        var runtime = AelisCycleDispatchScope.currentRuntime();
        if (runtime != null && runtime.hasActiveSeedProtection() && job != null
                && job.getClass().getName().equals("net.pedroksl.advanced_ae.common.logic.ExecutingCraftingJob")) {
            callback.setReturnValue(0);
        }
    }
}
