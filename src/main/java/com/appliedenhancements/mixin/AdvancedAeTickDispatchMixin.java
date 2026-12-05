package com.appliedenhancements.mixin;

import appeng.api.networking.energy.IEnergyService;
import appeng.me.service.CraftingService;
import com.appliedenhancements.runtime.QuantumCycleDispatch;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

@Pseudo
@Mixin(targets = "net.pedroksl.advanced_ae.common.logic.AdvCraftingCPULogic", remap = false, priority = 1300)
public abstract class AdvancedAeTickDispatchMixin {
    @WrapOperation(method = "tickCraftingLogic", at = @At(value = "INVOKE",
            target = "Lnet/pedroksl/advanced_ae/common/logic/AdvCraftingCPULogic;executeCrafting(ILappeng/me/service/CraftingService;Lappeng/api/networking/energy/IEnergyService;Lnet/minecraft/world/level/Level;)I"))
    private int appliedenhancements$dispatchQuantumTick(@Coerce Object cpu, int maxPatterns, CraftingService service,
            IEnergyService energy, Level level, Operation<Integer> original) {
        return ((QuantumCycleDispatch) cpu).appliedenhancements$dispatchTick(maxPatterns, service, energy, level, original);
    }
}
