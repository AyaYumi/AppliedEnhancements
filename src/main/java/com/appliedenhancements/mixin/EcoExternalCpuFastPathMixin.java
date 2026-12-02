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

@Pseudo
@Mixin(targets = "cn.dancingsnow.neoecoae.crafting.execution.ECOExternalCpuFastPath", remap = false)
public abstract class EcoExternalCpuFastPathMixin {
    @Inject(method = "execute(Ljava/lang/Object;Ljava/lang/Object;Lappeng/crafting/inv/ListCraftingInventory;ILappeng/me/service/CraftingService;Lappeng/api/networking/energy/IEnergyService;Lnet/minecraft/world/level/Level;)I",
            at = @At(value = "INVOKE", shift = At.Shift.AFTER,
                    target = "Lcn/dancingsnow/neoecoae/crafting/execution/ECOCraftingEnergyTransaction;returnIdleCredit(Lappeng/api/networking/energy/IEnergyService;)V"),
            cancellable = true, require = 0)
    private void appliedenhancements$deferStandardJob(Object cpu, Object job, ListCraftingInventory inventory,
            int maxPatterns, CraftingService crafting, IEnergyService energy, Level level,
            CallbackInfoReturnable<Integer> callback) {
        // Preserve ECO's credit refund. Zero leaves all operations to the selected host's work loop.
        if (AelisCycleDispatchScope.usesStandardWorkLoop(job, inventory)) {
            callback.setReturnValue(0);
        }
    }
}
