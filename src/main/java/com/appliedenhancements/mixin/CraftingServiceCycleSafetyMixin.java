package com.appliedenhancements.mixin;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.crafting.ICraftingSimulationRequester;
import appeng.api.stacks.AEKey;
import com.appliedenhancements.runtime.CraftingSubmissionScope;
import appeng.api.networking.IGrid;
import com.appliedenhancements.api.AelisPlannerControlApi;
import com.github.appliedenhancements.integration.ae2.CraftingCalculationProgressHandle;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.Level;
import java.math.BigInteger;
import java.util.concurrent.Future;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.me.service.CraftingService;
import com.appliedenhancements.runtime.AelisCycleDispatchScope;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = CraftingService.class, remap = false, priority = 1100)
public abstract class CraftingServiceCycleSafetyMixin {
    @Shadow @Final private IGrid grid;

    @WrapMethod(method = "beginCraftingCalculation")
    private Future<ICraftingPlan> appliedenhancements$captureSubmission(Level level, ICraftingSimulationRequester requester,
            AEKey key, long count, CalculationStrategy strategy, Operation<Future<ICraftingPlan>> original) {
        if (CraftingSubmissionScope.progress() != null
                || !AelisPlannerControlApi.isEnabled(grid)) {
            return original.call(level, requester, key, count, strategy);
        }
        var progress = new CraftingCalculationProgressHandle(1);
        var request = CraftingSubmissionScope.request();
        progress.requested(key, request != null && request.output().equals(key) ? request.amount() : BigInteger.valueOf(count));
        try (var scope = CraftingSubmissionScope.withProgress(progress)) {
            var future = original.call(level, requester, key, count, strategy);
            CraftingSubmissionScope.submitted(future, progress);
            return future;
        }
    }

    @ModifyReturnValue(method = "getProviders", at = @At("RETURN"))
    private Iterable<ICraftingProvider> appliedenhancements$batchActiveCycle(
            Iterable<ICraftingProvider> providers, IPatternDetails pattern) {
        return AelisCycleDispatchScope.providers(pattern, providers);
    }

}
