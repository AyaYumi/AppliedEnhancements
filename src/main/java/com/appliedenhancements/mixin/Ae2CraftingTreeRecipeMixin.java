package com.appliedenhancements.mixin;

import com.appliedenhancements.runtime.AelisPlanningLog;
import appeng.crafting.CraftingPlan;
import com.appliedenhancements.runtime.AelisJobBatchDispatch;
import com.appliedenhancements.config.PlannerIntegration;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import java.util.ArrayList;
import java.util.Map;
import java.util.function.BiConsumer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "com.neuvillette.ae2ct.api.RecipeHelper", remap = false)
public abstract class Ae2CraftingTreeRecipeMixin {
    @WrapOperation(method = "fromCraftingPlan", require = 0, at = @At(value = "INVOKE",
            target = "Ljava/util/Map;forEach(Ljava/util/function/BiConsumer;)V"))
    private static void appliedenhancements$optionalRecipes(Map<?, ?> times, BiConsumer<?, ?> collect,
            Operation<Void> original, @Local ArrayList<?> recipes, @Local(argsOnly = true) CraftingPlan plan) {
        if (!PlannerIntegration.enabled() && !AelisJobBatchDispatch.planned(plan)) {
            original.call(times, collect);
            return;
        }
        try {
            original.call(times, collect);
        } catch (RuntimeException | LinkageError | StackOverflowError failure) {
            // AE2CT writes this metadata unconditionally. Its empty recipe list is a valid wire value.
            recipes.clear();
            AelisPlanningLog.warning("ae2ct_recipes", "Could not build the optional crafting tree", failure);
        }
    }
}
