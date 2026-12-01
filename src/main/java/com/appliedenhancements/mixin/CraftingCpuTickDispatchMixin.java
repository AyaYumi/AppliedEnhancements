package com.appliedenhancements.mixin;

import appeng.api.networking.energy.IEnergyService;
import appeng.crafting.execution.CraftingCpuLogic;
import appeng.me.service.CraftingService;
import com.appliedenhancements.runtime.NativeCycleTickDispatch;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

// Outermost tick call-site wrapper: batchers (including Omni at 1200) can bypass executeCrafting.
@Mixin(value = CraftingCpuLogic.class, remap = false, priority = 1300)
public abstract class CraftingCpuTickDispatchMixin {
    @WrapOperation(method = "tickCraftingLogic", at = @At(value = "INVOKE",
            target = "Lappeng/crafting/execution/CraftingCpuLogic;executeCrafting(ILappeng/me/service/CraftingService;Lappeng/api/networking/energy/IEnergyService;Lnet/minecraft/world/level/Level;)I"))
    private int appliedenhancements$boundScheduledDispatch(CraftingCpuLogic cpu, int maxPatterns,
            CraftingService service, IEnergyService energy, Level level, Operation<Integer> original) {
        return ((NativeCycleTickDispatch) cpu).appliedenhancements$dispatchTick(
                level, original, cpu, maxPatterns, service, energy, level);
    }
}
