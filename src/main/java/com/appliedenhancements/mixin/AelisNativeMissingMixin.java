package com.appliedenhancements.mixin;

import appeng.api.stacks.AEKey;
import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.crafting.ICraftingService;
import appeng.crafting.CraftingTreeProcess;
import com.appliedenhancements.config.PlannerIntegration;
import com.github.appliedenhancements.crafting.aelis.AelisTreeTraversal;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import appeng.crafting.CraftingCalculation;
import appeng.crafting.CraftingTreeNode;
import appeng.crafting.inv.CraftingSimulationState;
import com.appliedenhancements.runtime.CraftingPlannerIntervention;
import com.github.appliedenhancements.integration.ae2.AelisBigIntegerCraftingTracker;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import java.math.BigInteger;
import java.util.Collection;
import java.util.List;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = CraftingTreeNode.class, remap = false)
public abstract class AelisNativeMissingMixin implements AelisTreeTraversal.IndexedNode {
    @Shadow @Final private CraftingTreeProcess parent;
    @Shadow @Final private CraftingCalculation job;
    @Unique private AelisTreeTraversal.Ancestors aelis$ancestorIndex;

    @WrapOperation(method = {"findCraftedStack", "buildChildPatterns"}, at = @At(value = "INVOKE",
            target = "Lappeng/api/networking/crafting/ICraftingService;getCraftingFor(Lappeng/api/stacks/AEKey;)Ljava/util/Collection;"))
    private Collection<IPatternDetails> aelis$lookupPatterns(
            ICraftingService service, AEKey key, Operation<Collection<IPatternDetails>> original) {
        var misses = ((AelisTreeTraversal.Calculation) job).aelis$patternMisses(service);
        if (misses != null && misses.contains(key)) return List.of();
        var patterns = original.call(service, key);
        if (misses != null && patterns.isEmpty()) misses.add(key);
        return patterns;
    }

    @Override public CraftingTreeProcess aelis$parentProcess() { return parent; }
    @Override public AelisTreeTraversal.Ancestors aelis$cachedAncestors() { return aelis$ancestorIndex; }
    @Override public void aelis$cacheAncestors(AelisTreeTraversal.Ancestors context) {
        aelis$ancestorIndex = context;
    }

    @Inject(method = "notRecursive", at = @At("HEAD"), cancellable = true)
    private void aelis$filterCandidate(IPatternDetails pattern, CallbackInfoReturnable<Boolean> callback) {
        if (PlannerIntegration.planningEnabled()) callback.setReturnValue(aelis$ancestors().permits(pattern));
    }

    @Inject(method = "getNodeCount", at = @At("HEAD"), cancellable = true)
    private void aelis$countBuiltNodes(CallbackInfoReturnable<Long> callback) {
        if (PlannerIntegration.planningEnabled()) {
            callback.setReturnValue(AelisTreeTraversal.count((CraftingTreeNode) (Object) this, false));
        }
    }

    @Inject(method = "hasMultiplePaths", at = @At("HEAD"), cancellable = true)
    private void aelis$findChoice(CallbackInfoReturnable<Boolean> callback) {
        if (PlannerIntegration.planningEnabled()) {
            callback.setReturnValue(AelisTreeTraversal.count((CraftingTreeNode) (Object) this, true) != 0);
        }
    }

    @WrapOperation(method = "request", at = @At(value = "INVOKE",
            target = "Lappeng/crafting/CraftingCalculation;addMissing(Lappeng/api/stacks/AEKey;J)V"))
    private void appliedenhancements$stageNativeMissing(CraftingCalculation calculation,
            AEKey key, long amount, Operation<Void> original,
            @Local(argsOnly = true) CraftingSimulationState inventory) {
        if (CraftingPlannerIntervention.stagesMissing()
                && inventory instanceof AelisBigIntegerCraftingTracker tracker) {
            if (amount < 0) {
                throw new ArithmeticException("Native crafting shortfall overflow");
            }
            if (amount > 0) {
                tracker.appliedenhancements$recordBigIntegerMissing(key, BigInteger.valueOf(amount));
            }
        } else {
            original.call(calculation, key, amount);
        }
    }
}
