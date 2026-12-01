package com.appliedenhancements.mixin;

import appeng.api.networking.energy.IEnergyService;
import appeng.me.service.CraftingService;
import com.appliedenhancements.runtime.QuantumCycleDispatch;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

@Pseudo
@Mixin(targets = "net.pedroksl.advanced_ae.common.logic.AdvCraftingCPULogic", remap = false, priority = 1300)
public abstract class AdvancedAeTickDispatchMixin {
    @Shadow public abstract int executeCrafting(int maxPatterns, CraftingService service, IEnergyService energy, Level level);

    @WrapOperation(method = "tickCraftingLogic", at = @At(value = "INVOKE",
            target = "Lnet/pedroksl/advanced_ae/common/logic/AdvCraftingCPULogic;executeCrafting(ILappeng/me/service/CraftingService;Lappeng/api/networking/energy/IEnergyService;Lnet/minecraft/world/level/Level;)I"))
    private int appliedenhancements$dispatchQuantumTick(@Coerce Object cpu, int maxPatterns, CraftingService service,
            IEnergyService energy, Level level, Operation<Integer> original) {
        // Thunderbolt can push real work at this call site without ever entering executeCrafting.
        // Only the latter contains our input, acceptance and return guards.
        if (((QuantumCycleDispatch) cpu).appliedenhancements$requiresOrderedDispatch()) {
            return executeCrafting(maxPatterns, service, energy, level);
        }
        return original.call(cpu, maxPatterns, service, energy, level);
    }
}
