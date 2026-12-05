package com.appliedenhancements.mixin;

import appeng.api.config.Actionable;
import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.networking.crafting.ICraftingRequester;
import appeng.api.networking.crafting.ICraftingSubmitResult;
import appeng.api.networking.security.IActionSource;
import appeng.api.networking.energy.IEnergyService;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.inv.ICraftingInventory;
import appeng.crafting.inv.ListCraftingInventory;
import com.appliedenhancements.api.AelisCycleExecutionApi;
import com.appliedenhancements.api.AelisBatchExecutionContext;
import com.appliedenhancements.api.AelisCycleRuntimeController;
import com.appliedenhancements.runtime.AelisCycleDispatchScope;
import com.appliedenhancements.runtime.AelisJobBatchDispatch;
import com.appliedenhancements.runtime.AdvancedAeCycleRecovery;
import com.appliedenhancements.runtime.QuantumCycleDispatch;
import com.appliedenhancements.runtime.AdvancedAeBatchDispatch;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import appeng.me.service.CraftingService;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
// Keep the guarded inventory outside batching wrappers, including their extractions after original.call.
// Apply after optional observer mixins such as AE2 Crafting Time so their
// executeCrafting hooks remain visible inside this cycle wrapper.
@Mixin(targets = "net.pedroksl.advanced_ae.common.logic.AdvCraftingCPULogic", remap = false, priority = 900)
public abstract class AdvancedAeCraftingCycleMixin implements QuantumCycleDispatch,
        com.appliedenhancements.api.AelisCycleRuntimeAccess {
    @Shadow public abstract ListCraftingInventory getInventory();
    @Shadow public abstract GenericStack getFinalJobOutput();
    @Shadow public abstract boolean hasJob();
    @Shadow public abstract long getWaitingFor(AEKey key);
    @Shadow public abstract ICraftingLink getLastLink();
    @Unique private boolean appliedenhancements$dispatchSuspended;
    @Shadow public abstract int executeCrafting(int maxPatterns, CraftingService service, IEnergyService energy, Level level);
    @Shadow private void postChange(AEKey key) { throw new AssertionError(); }
    @Shadow public abstract void cancel();
    @Shadow private void finishJob(boolean success) { throw new AssertionError(); }

    @Unique private AelisCycleRuntimeController appliedenhancements$cycleRuntime;
    @Unique private boolean appliedenhancements$aelisJob;
    @Unique private ICraftingLink appliedenhancements$batchLink;
    @Unique private boolean appliedenhancements$batchAccounted;
    @Unique private boolean appliedenhancements$finishAfterBatch;
    @Unique private boolean appliedenhancements$callingTickHost;
    @Unique private int appliedenhancements$dispatchDepth;
    @Unique private boolean appliedenhancements$retainingCycleOutput;
    @Unique private static final String APPLIEDENHANCEMENTS_FINISH_TAG = "appliedenhancementsBatchFinalReturned";
    @Unique private static final String APPLIEDENHANCEMENTS_CYCLE_TAG = "appliedenhancementsCycleRuntime";

    @Override
    public AelisCycleRuntimeController aelis$getCycleRuntime() {
        return hasJob() ? appliedenhancements$cycleRuntime : null;
    }

    @Override
    public boolean appliedenhancements$requiresOrderedDispatch() {
        return appliedenhancements$cycleRuntime != null && appliedenhancements$cycleRuntime.hasActiveSeedProtection()
                && !AelisJobBatchDispatch.externallyOwned(this);
    }

    @Unique
    private AelisCycleRuntimeController appliedenhancements$localRuntime() {
        return appliedenhancements$cycleRuntime != null && !AelisJobBatchDispatch.externallyOwned(this)
                ? appliedenhancements$cycleRuntime : null;
    }

    @ModifyVariable(method = "trySubmitJob", at = @At("HEAD"), argsOnly = true)
    private ICraftingPlan appliedenhancements$normalizeCyclePlan(ICraftingPlan plan) {
        return AelisCycleExecutionApi.preparePlan(plan);
    }

    @Inject(method = "trySubmitJob", at = @At("RETURN"))
    private void appliedenhancements$startCycle(IGrid grid, ICraftingPlan plan,
            IActionSource source, ICraftingRequester requester,
            CallbackInfoReturnable<ICraftingSubmitResult> callback) {
        if (callback.getReturnValue() != null && callback.getReturnValue().successful() && hasJob()) {
            appliedenhancements$aelisJob = AelisJobBatchDispatch.planned(plan);
            appliedenhancements$finishAfterBatch = false;
            appliedenhancements$cycleRuntime = AelisCycleExecutionApi.getPlan(plan)
                    .map(AelisCycleRuntimeController::withCyclePhase).orElse(null);
        }
    }

    @WrapOperation(method = "executeCrafting", at = @At(value = "INVOKE",
            target = "Lappeng/crafting/execution/CraftingCpuHelper;extractPatternInputs(Lappeng/api/crafting/IPatternDetails;Lappeng/crafting/inv/ICraftingInventory;Lnet/minecraft/world/level/Level;Lappeng/api/stacks/KeyCounter;Lappeng/api/stacks/KeyCounter;)[Lappeng/api/stacks/KeyCounter;"))
    private KeyCounter[] appliedenhancements$guardInputs(IPatternDetails pattern,
            ICraftingInventory inventory, Level level, KeyCounter outputs,
            KeyCounter remainders, Operation<KeyCounter[]> original) {
        var runtime = AelisCycleDispatchScope.currentRuntime();
        if (runtime == null || runtime != appliedenhancements$cycleRuntime) return original.call(pattern, inventory, level, outputs, remainders);
        var guarded = AelisCycleExecutionApi.guardInputs(runtime, pattern.getDefinition(), inventory);
        return guarded == null ? null : original.call(pattern, guarded, level, outputs, remainders);
    }

    @Unique
    private boolean appliedenhancements$standardAelisPass() {
        return appliedenhancements$aelisJob && (AelisJobBatchDispatch.available()
                || appliedenhancements$cycleRuntime != null && appliedenhancements$cycleRuntime.hasActiveSeedProtection()
                || appliedenhancements$finishAfterBatch || appliedenhancements$dispatchSuspended)
                && !AelisJobBatchDispatch.externallyOwned(this);
    }

    @Override
    public int appliedenhancements$dispatchTick(int maxPatterns, CraftingService service, IEnergyService energy,
            Level level, Operation<Integer> original) {
        if (appliedenhancements$dispatchDepth != 0) return 0;
        if (!appliedenhancements$standardAelisPass()) return original.call(this, maxPatterns, service, energy, level);
        return appliedenhancements$runPass(maxPatterns, service, energy, level, original, true, true);
    }

    @WrapMethod(method = "executeCrafting")
    private int appliedenhancements$withCycleScope(int maxPatterns, CraftingService craftingService,
            IEnergyService energyService, Level level, Operation<Integer> original) {
        if (!appliedenhancements$aelisJob && appliedenhancements$cycleRuntime == null) {
            return original.call(maxPatterns, craftingService, energyService, level);
        }
        if (appliedenhancements$dispatchDepth != 0) {
            // A tick accelerator declined: continue the host body once, without trying the batch again.
            if (!appliedenhancements$callingTickHost) return 0;
            appliedenhancements$callingTickHost = false;
            try {
                return original.call(maxPatterns, craftingService, energyService, level);
            } finally {
                appliedenhancements$callingTickHost = true;
            }
        }
        return appliedenhancements$runPass(maxPatterns, craftingService, energyService, level, original,
                false, appliedenhancements$standardAelisPass());
    }

    @Unique
    private int appliedenhancements$runPass(int maxPatterns, CraftingService craftingService,
            IEnergyService energyService, Level level, Operation<Integer> original, boolean tick, boolean managed) {
        var link = managed ? getLastLink() : null;
        if (managed) {
            if (maxPatterns <= 0 || link == null || link.isCanceled() || appliedenhancements$dispatchSuspended) return 0;
            if (appliedenhancements$finishAfterBatch) {
                appliedenhancements$finishReturnedJob();
                return 0;
            }
        }
        var standardJob = managed ? AdvancedAeBatchDispatch.currentJob(this) : null;
        var stock = managed ? getInventory() : null;
        try (var scope = AelisCycleDispatchScope.open(() -> managed ? appliedenhancements$cycleRuntime : null, standardJob, stock)) {
            int executed = 0;
            appliedenhancements$dispatchDepth++;
            try {
                if (managed && AelisJobBatchDispatch.available()) {
                    appliedenhancements$batchLink = link;
                    appliedenhancements$batchAccounted = false;
                    try {
                        executed = AdvancedAeBatchDispatch.execute(this, standardJob, appliedenhancements$cycleRuntime,
                                link.getCraftingID(), stock, maxPatterns, craftingService, energyService, level,
                                this::postChange, () -> appliedenhancements$batchAccounted = true,
                                () -> appliedenhancements$dispatchSuspended = true);
                        if (executed < 0) return 0; // Ambiguous ownership: suspended, no fallback or completion.
                    } finally {
                        appliedenhancements$batchLink = null;
                    }
                }
                if (executed == 0 && (!managed || getLastLink() == link && !link.isCanceled()
                        && !appliedenhancements$dispatchSuspended && !appliedenhancements$finishAfterBatch)) {
                    if (tick) {
                        appliedenhancements$callingTickHost = true;
                        try {
                            // Only protected fallback bypasses accelerators that skip the guarded extract/push loop.
                            executed = appliedenhancements$requiresOrderedDispatch()
                                    ? executeCrafting(maxPatterns, craftingService, energyService, level)
                                    : original.call(this, maxPatterns, craftingService, energyService, level);
                        } finally {
                            appliedenhancements$callingTickHost = false;
                        }
                    } else {
                        executed = original.call(maxPatterns, craftingService, energyService, level);
                    }
                }
            } finally {
                appliedenhancements$dispatchDepth--;
            }
            if (executed >= 0 && (!managed || getLastLink() == link && !appliedenhancements$dispatchSuspended)) {
                appliedenhancements$finishReturnedJob();
            }
            return executed;
        }
    }

    @WrapOperation(method = "executeCrafting", at = @At(value = "INVOKE",
            target = "Lappeng/api/networking/crafting/ICraftingProvider;pushPattern(Lappeng/api/crafting/IPatternDetails;[Lappeng/api/stacks/KeyCounter;)Z"))
    private boolean appliedenhancements$advanceCycle(ICraftingProvider provider,
            IPatternDetails pattern, KeyCounter[] inputs, Operation<Boolean> original) {
        var runtime = AelisCycleDispatchScope.currentRuntime();
        if (runtime == null || runtime != appliedenhancements$cycleRuntime) return original.call(provider, pattern, inputs);
        AelisBatchExecutionContext.Dispatch dispatch;
        try {
            dispatch = AelisBatchExecutionContext.beginProviderDispatch(
                    runtime, pattern.getDefinition(), inputs);
        } catch (IllegalStateException invalidBatch) {
            com.appliedenhancements.runtime.AelisPlanningLog.warn("Rejected invalid AELIS quantum CPU batch: {}", invalidBatch.getMessage());
            return false;
        }
        try (dispatch) {
            boolean accepted = original.call(provider, pattern, inputs);
            if (accepted) dispatch.accepted();
            return accepted;
        }
    }

    @WrapMethod(method = "insert")
    private long appliedenhancements$retainOutput(AEKey key, long amount, Actionable mode,
            Operation<Long> original) {
        var runtime = appliedenhancements$localRuntime();
        if (runtime == null || key == null) return original.call(key, amount, mode);
        long before = mode == Actionable.MODULATE ? getWaitingFor(key) : 0;
        long accepted = appliedenhancements$insertRetainedOutput(runtime, key, amount, mode, original);
        if (mode == Actionable.MODULATE) {
            runtime.recordReturned(key, Math.max(0, Math.min(amount, before - getWaitingFor(key))));
            appliedenhancements$finishReturnedJob();
        }
        return accepted;
    }

    @Unique
    private long appliedenhancements$insertRetainedOutput(AelisCycleRuntimeController runtime, AEKey key,
            long amount, Actionable mode, Operation<Long> original) {
        var output = getFinalJobOutput();
        if (!runtime.hasActiveSeedProtection() || amount <= 0 || output == null || !key.matches(output)) {
            return original.call(key, amount, mode);
        }
        long stored = getInventory().extract(key, Long.MAX_VALUE, Actionable.SIMULATE);
        amount = Math.min(amount, getWaitingFor(key));
        if (amount <= 0) {
            return 0;
        }
        long retain = runtime.amountToRetain(key, amount, stored);
        if (retain <= 0) {
            return original.call(key, amount, mode);
        }
        long retained;
        boolean previous = appliedenhancements$retainingCycleOutput;
        appliedenhancements$retainingCycleOutput = true;
        try {
            // AdvancedAE handles waiting counts, elapsed work and inventory insertion itself.
            retained = original.call(key, retain, mode);
        } finally {
            appliedenhancements$retainingCycleOutput = previous;
        }
        if (retained < retain || amount == retain) {
            return retained;
        }
        return retained + original.call(key, amount - retain, mode);
    }

    @WrapOperation(method = "insert", at = @At(value = "INVOKE",
            target = "Lappeng/api/stacks/AEKey;matches(Lappeng/api/stacks/GenericStack;)Z"))
    private boolean appliedenhancements$storeProtectedOutput(AEKey key, GenericStack output,
            Operation<Boolean> original) {
        return !appliedenhancements$retainingCycleOutput && original.call(key, output);
    }

    @Inject(method = "writeToNBT", at = @At("RETURN"))
    private void appliedenhancements$saveCycle(CompoundTag tag,
            CallbackInfo callback) {
        if (hasJob() && (appliedenhancements$dispatchSuspended || appliedenhancements$batchLink != null
                && appliedenhancements$batchLink == getLastLink() && !appliedenhancements$batchAccounted)) {
            tag.putBoolean(AelisJobBatchDispatch.SUSPENDED_TAG, true);
        } else {
            tag.remove(AelisJobBatchDispatch.SUSPENDED_TAG);
        }
        if (hasJob()) tag.putBoolean(AelisJobBatchDispatch.JOB_TAG, appliedenhancements$aelisJob);
        else tag.remove(AelisJobBatchDispatch.JOB_TAG);
        if (hasJob() && appliedenhancements$finishAfterBatch) tag.putBoolean(APPLIEDENHANCEMENTS_FINISH_TAG, true);
        else tag.remove(APPLIEDENHANCEMENTS_FINISH_TAG);
        if (hasJob() && appliedenhancements$cycleRuntime != null
                && appliedenhancements$cycleRuntime.hasActiveSeedProtection()) {
            tag.put(APPLIEDENHANCEMENTS_CYCLE_TAG,
                    AelisCycleExecutionApi.writeRuntime(appliedenhancements$cycleRuntime));
        } else {
            tag.remove(APPLIEDENHANCEMENTS_CYCLE_TAG);
        }
    }

    @Inject(method = "readFromNBT", at = @At("RETURN"))
    private void appliedenhancements$loadCycle(CompoundTag tag,
            CallbackInfo callback) {
        appliedenhancements$dispatchSuspended = hasJob() && tag.getBoolean(AelisJobBatchDispatch.SUSPENDED_TAG);
        boolean hasOrigin = tag.contains(AelisJobBatchDispatch.JOB_TAG);
        appliedenhancements$aelisJob = hasJob() && tag.getBoolean(AelisJobBatchDispatch.JOB_TAG);
        appliedenhancements$finishAfterBatch = false;
        boolean saved = hasJob() && tag.contains(APPLIEDENHANCEMENTS_CYCLE_TAG);
        appliedenhancements$cycleRuntime = saved
                ? AelisCycleExecutionApi.readRuntime(tag.getCompound(APPLIEDENHANCEMENTS_CYCLE_TAG)).orElse(null) : null;
        if (saved && appliedenhancements$cycleRuntime == null) {
            com.appliedenhancements.runtime.AelisPlanningLog.error("Invalid AELIS quantum CPU cycle state; cancelling job safely");
            cancel();
        } else if (hasJob() && !AelisJobBatchDispatch.externallyOwned(this)) {
            if (saved) {
                AdvancedAeCycleRecovery.reconcile(this, appliedenhancements$cycleRuntime);
            } else if (!hasOrigin) {
                appliedenhancements$cycleRuntime = AdvancedAeCycleRecovery.recover(this, getInventory());
            }
            appliedenhancements$cycleRuntime = AdvancedAeCycleRecovery.prepare(this, appliedenhancements$cycleRuntime);
        }
        appliedenhancements$aelisJob |= appliedenhancements$cycleRuntime != null;
        // Do not infer a finish request from an external host's projected remaining amount.
        appliedenhancements$finishAfterBatch = appliedenhancements$aelisJob && appliedenhancements$cycleRuntime == null
                && tag.getBoolean(APPLIEDENHANCEMENTS_FINISH_TAG);
    }

    @WrapMethod(method = "finishJob")
    private void appliedenhancements$awaitCycleReturns(boolean success, Operation<Void> original) {
        if (success && appliedenhancements$cycleRuntime == null && appliedenhancements$batchLink != null
                && getLastLink() == appliedenhancements$batchLink) {
            // The synchronous return settled the final output. Keep the job alive through task/power accounting.
            appliedenhancements$finishAfterBatch = true;
            return;
        }
        if (success) {
            if (appliedenhancements$finishAfterBatch && appliedenhancements$dispatchSuspended && !AelisJobBatchDispatch.externallyOwned(this)) return;
            var runtime = appliedenhancements$localRuntime();
            if (runtime != null && (appliedenhancements$dispatchDepth > 0 || !runtime.isCyclePhaseComplete())) return;
        }
        original.call(success);
    }

    @Unique
    private void appliedenhancements$finishReturnedJob() {
        if (appliedenhancements$dispatchDepth != 0 || !hasJob()) return;
        if (appliedenhancements$finishAfterBatch && !appliedenhancements$dispatchSuspended && !AelisJobBatchDispatch.externallyOwned(this)
                || appliedenhancements$cycleRuntime != null && appliedenhancements$cycleRuntime.isCyclePhaseComplete()
                        && !AelisJobBatchDispatch.externallyOwned(this) && AdvancedAeCycleRecovery.isOutputComplete(this)) {
            finishJob(true);
        }
    }

    @Inject(method = "finishJob", at = @At("TAIL"))
    private void appliedenhancements$finishCycle(boolean success, CallbackInfo callback) {
        if (!hasJob()) {
            appliedenhancements$dispatchSuspended = false;
            appliedenhancements$aelisJob = false;
            appliedenhancements$cycleRuntime = null;
            appliedenhancements$finishAfterBatch = false;
        }
    }
}
