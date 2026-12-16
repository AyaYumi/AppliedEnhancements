package com.appliedenhancements.mixin;

import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.crafting.ICraftingService;
import appeng.api.networking.crafting.ICraftingSimulationRequester;
import appeng.api.networking.security.IActionSource;
import appeng.api.networking.storage.IStorageService;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.CraftBranchFailure;
import appeng.crafting.CraftingCalculation;
import appeng.crafting.CraftingPlan;
import appeng.crafting.CraftingTreeNode;
import appeng.crafting.inv.CraftingSimulationState;
import appeng.crafting.inv.NetworkCraftingSimulationState;
import com.appliedenhancements.api.AelisCalculationAdmission;
import com.appliedenhancements.api.AelisPlannerControlApi;
import com.appliedenhancements.api.AelisCraftingPlanner;
import com.appliedenhancements.api.AelisExactCraftingPlanApi;
import com.appliedenhancements.api.AelisExactRequest;
import com.appliedenhancements.config.PlannerIntegration;
import com.appliedenhancements.runtime.CraftingSubmissionScope;
import com.appliedenhancements.runtime.ExactRequestScope;
import com.github.appliedenhancements.integration.ae2.CraftingCalculationProgressHandle;
import com.github.appliedenhancements.integration.ae2.AelisCalculationPath;
import com.github.appliedenhancements.integration.ae2.AelisCalculationPathCarrier;
import com.github.appliedenhancements.integration.ae2.AelisBigIntegerCraftAmountsCarrier;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.math.BigInteger;
import java.util.HashSet;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Semaphore;

@Mixin(value = CraftingCalculation.class, remap = false)
public abstract class AelisCraftingCalculationMixin implements AelisCalculationAdmission,
        com.github.appliedenhancements.crafting.aelis.AelisTreeTraversal.Calculation {
    @Unique private static final int AELIS_MAX_COMPATIBILITY_STEPS = 4_000_000;
    @Unique private int aelis$compatibilitySteps;
    @Shadow private int incTime;
    @Unique private volatile long aelis$sliceDeadline;
    @Unique private long aelis$lookupSlice;
    @Unique private Set<AEKey> aelis$missingPatterns;
    @Unique private Object aelis$checkedProviders;
    @Unique private long aelis$providerSlice;
    @Unique private boolean aelis$hasTearCard;

    @Override public boolean aelis$mayHaveTearCard(Object network, BooleanSupplier inspectProviders) {
        long slice = aelis$sliceDeadline;
        if (slice == 0) return true;
        if (aelis$checkedProviders != network || aelis$providerSlice != slice) {
            aelis$hasTearCard = inspectProviders.getAsBoolean();
            aelis$checkedProviders = network;
            aelis$providerSlice = slice;
        }
        return aelis$hasTearCard;
    }

    @Inject(method = "simulateFor", at = @At("HEAD"))
    private void aelis$startSlice(int microseconds, CallbackInfoReturnable<Boolean> callback) {
        if (!appliedenhancements$useAelis) return;
        long budgetNanos = microseconds * 1000L;
        // Preserve native pause checks and the pack's throughput setting. Cap prolonged slices
        // at a share of half a normal tick, distributed in the same proportions as AE2's budget.
        long totalMicros = Math.max(1L, appeng.core.AEConfig.instance().getCraftingCalculationTimePerTick() * 1000L);
        long maxSlice = 25_000_000L * Math.min(microseconds, totalMicros) / totalMicros;
        aelis$sliceDeadline = System.nanoTime() + Math.max(budgetNanos, maxSlice);
    }

    @Inject(method = "handlePausing", at = @At("HEAD"))
    private void aelis$checkSliceDeadline(CallbackInfo callback) {
        // Some integrations check AE2's stopwatch only once every 100,000 operations.
        // One deep traversal can otherwise hold the server in simulateFor for seconds.
        long deadline = aelis$sliceDeadline;
        if (deadline != 0 && System.nanoTime() - deadline >= 0) incTime = Integer.MAX_VALUE;
    }

    @Override public Set<AEKey> aelis$patternMisses(ICraftingService service) {
        long slice = aelis$sliceDeadline;
        if (slice == 0 || service != molecularmanipulator$craftingService) return null;
        // The server may change providers or their fuzzy filters between simulation slices.
        if (aelis$missingPatterns == null) aelis$missingPatterns = new HashSet<>();
        if (aelis$lookupSlice != slice) {
            aelis$missingPatterns.clear();
            aelis$lookupSlice = slice;
        }
        return aelis$missingPatterns;
    }

    @Override public void aelis$compatibilityStep() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        handlePausing();
        if (++aelis$compatibilitySteps > AELIS_MAX_COMPATIBILITY_STEPS) {
            throw new IllegalStateException("Crafting compatibility execution exceeded " + AELIS_MAX_COMPATIBILITY_STEPS + " work steps");
        }
        if (molecularmanipulator$calculationProgress != null) molecularmanipulator$calculationProgress.workStep();
    }

    @Unique
    private static final int MOLECULARMANIPULATOR_MAX_BACKGROUND_CALCULATIONS =
            Math.max(1, Math.min(8, Runtime.getRuntime().availableProcessors() / 2));
    @Unique
    private static final Semaphore MOLECULARMANIPULATOR_CALCULATION_SLOTS =
            new Semaphore(MOLECULARMANIPULATOR_MAX_BACKGROUND_CALCULATIONS, true);
    @Unique
    private static final Semaphore MOLECULARMANIPULATOR_INTERACTIVE_SLOT = new Semaphore(1, true);

    @Shadow @Final private long requestedAmount;
    @Shadow @Final private CalculationStrategy strategy;
    @Shadow @Final private CraftingTreeNode tree;

    @Shadow
    public abstract AEKey getOutput();

    @Shadow
    abstract void handlePausing() throws InterruptedException;

    @Shadow
    public abstract KeyCounter getMissingItems();

    @Shadow
    public abstract boolean isSimulation();

    @Unique
    private boolean molecularmanipulator$interactiveRequest;
    @Unique
    private AelisCraftingPlanner molecularmanipulator$aelisSession;
    @Unique
    private long molecularmanipulator$aelisNodeCount = -1;
    @Unique
    private AelisCalculationPath molecularmanipulator$calculationPath =
            AelisCalculationPath.AE2_NATIVE;
    @Unique
    private CraftingCalculationProgressHandle molecularmanipulator$calculationProgress;
    @Unique
    private ICraftingService molecularmanipulator$craftingService;
    @Unique
    private AelisExactRequest appliedenhancements$submittedExactAmount;
    @Unique
    private boolean appliedenhancements$useAelis;
    @Unique
    private boolean appliedenhancements$probingExactPartial;
    @Unique
    private boolean appliedenhancements$exactProbeShortage;

    @Override public ICraftingService aelis$craftingService() {
        return molecularmanipulator$craftingService;
    }

    @Override
    public boolean aelis$isAelisAdmitted() {
        return appliedenhancements$useAelis;
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void molecularmanipulator$captureRequest(Level level, IGrid grid,
            ICraftingSimulationRequester requester, GenericStack output,
            CalculationStrategy strategy, CallbackInfo callback) {
        var submitted = CraftingSubmissionScope.request();
        molecularmanipulator$calculationProgress = CraftingSubmissionScope.progress();
        if (!appliedenhancements$useAelis) return;
        if (submitted != null && submitted.output().equals(output.what())
                && submitted.amount().bitLength() > 63
                && output.amount() == Long.MAX_VALUE) {
            appliedenhancements$submittedExactAmount = new AelisExactRequest(submitted.amount());
        }
        molecularmanipulator$craftingService = grid.getCraftingService();
        var source = requester.getActionSource();
        molecularmanipulator$interactiveRequest = source != null && source.player().isPresent();
    }

    @WrapOperation(method = "<init>", at = @At(value = "NEW", target = "appeng/crafting/inv/NetworkCraftingSimulationState"))
    private NetworkCraftingSimulationState aelis$captureInventory(IStorageService storage, IActionSource source,
            Operation<NetworkCraftingSimulationState> original, @Local(argsOnly = true) IGrid grid) {
        appliedenhancements$useAelis = AelisPlannerControlApi.isEnabled(grid);
        try (var scope = new PlannerIntegration.PlanningScope(appliedenhancements$useAelis)) {
            return original.call(storage, source);
        }
    }

    @WrapMethod(method = "run")
    private ICraftingPlan molecularmanipulator$trackAelisCalculation(
            Operation<ICraftingPlan> original) {
        try (var mode = new PlannerIntegration.PlanningScope(appliedenhancements$useAelis)) {
            if (appliedenhancements$useAelis) {
                var previous = ACTIVE.get();
                ACTIVE.set(this);
                try {
                    return appliedenhancements$runAelis(original);
                } finally {
                    if (previous == null) ACTIVE.remove(); else ACTIVE.set(previous);
                }
            }
            var progress = molecularmanipulator$calculationProgress;
            try {
                var plan = original.call();
                if (progress != null) progress.complete(molecularmanipulator$finalCalculationPath(plan));
                return plan;
            } catch (RuntimeException | Error failure) {
                molecularmanipulator$finishFailedProgress(progress, failure);
                throw failure;
            }
        }
    }

    @Unique
    private ICraftingPlan appliedenhancements$runAelis(Operation<ICraftingPlan> original) {
        var progress = molecularmanipulator$calculationProgress;

        boolean backgroundSlot = false;
        boolean interactiveSlot = false;
        if (Thread.currentThread().isInterrupted()) {
            if (progress != null) {
                progress.cancel();
            }
            throw new CancellationException("Crafting calculation was cancelled before execution");
        }
        if (progress != null) {
            progress.waitingForSlot();
        }
        try {
            if (molecularmanipulator$interactiveRequest) {
                backgroundSlot = MOLECULARMANIPULATOR_CALCULATION_SLOTS.tryAcquire();
                if (!backgroundSlot) {
                    molecularmanipulator$acquireCalculationSlot(
                            MOLECULARMANIPULATOR_INTERACTIVE_SLOT);
                    interactiveSlot = true;
                }
            } else {
                molecularmanipulator$acquireCalculationSlot(
                        MOLECULARMANIPULATOR_CALCULATION_SLOTS);
                backgroundSlot = true;
            }
        } catch (CancellationException cancellation) {
            if (progress != null) {
                progress.cancel();
            }
            throw cancellation;
        }
        try (var submittedAmount = appliedenhancements$submittedExactAmount != null
                && ExactRequestScope.current() == null
                        ? new ExactRequestScope(appliedenhancements$submittedExactAmount) : null) {
            if (Thread.currentThread().isInterrupted()) {
                throw new CancellationException(
                        "Crafting calculation was cancelled before execution");
            }
            ICraftingPlan plan = original.call();
            if (progress != null) {
                progress.complete(molecularmanipulator$finalCalculationPath(plan));
            }
            return plan;
        } catch (RuntimeException | Error failure) {
            molecularmanipulator$finishFailedProgress(progress, failure);
            throw failure;
        } finally {
            if (backgroundSlot) {
                MOLECULARMANIPULATOR_CALCULATION_SLOTS.release();
            }
            if (interactiveSlot) {
                MOLECULARMANIPULATOR_INTERACTIVE_SLOT.release();
            }
        }
    }

    @Unique
    private static void molecularmanipulator$finishFailedProgress(
            CraftingCalculationProgressHandle progress, Throwable failure) {
        if (progress == null) {
            return;
        }
        if (Thread.currentThread().isInterrupted()
                || molecularmanipulator$isCancellation(failure)) {
            progress.cancel();
        } else {
            progress.fail();
        }
    }

    @Unique
    private static boolean molecularmanipulator$isCancellation(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof CancellationException
                    || current instanceof InterruptedException) {
                return true;
            }
        }
        return false;
    }

    @Unique
    private AelisCalculationPath molecularmanipulator$finalCalculationPath(
            ICraftingPlan plan) {
        AelisCalculationPath carriedPath = plan instanceof AelisCalculationPathCarrier carrier
                ? carrier.molecularmanipulator$getCalculationPath()
                : null;
        return carriedPath != null && carriedPath.isAelisAttempt() ? carriedPath : AelisCalculationPath.AE2_NATIVE;
    }

    @Unique
    private static void molecularmanipulator$acquireCalculationSlot(Semaphore semaphore) {
        try {
            semaphore.acquire();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new CancellationException(
                    "Crafting calculation was cancelled while waiting for an execution slot");
        }
    }


    @WrapOperation(method = "computePlan", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lappeng/crafting/CraftingCalculation;runCraftAttempt(ZJ)Lappeng/crafting/CraftingPlan;"))
    private CraftingPlan appliedenhancements$searchExactPartial(CraftingCalculation calculation,
            boolean simulation, long amount, Operation<CraftingPlan> original) throws InterruptedException {
        var request = ExactRequestScope.current();
        if (strategy != CalculationStrategy.CRAFT_LESS || request == null || request.amount().bitLength() <= 63) {
            return original.call(calculation, simulation, amount);
        }

        appliedenhancements$probingExactPartial = true;
        try {
            var full = appliedenhancements$probeExactAmount(calculation, amount, request, original);
            if (full != null) {
                return full;
            }

            // Bracket the attainable quantity from below before bisecting. A huge
            // request with little stock should not cost one attempt per input bit.
            BigInteger lower = BigInteger.valueOf(Long.MAX_VALUE);
            BigInteger upper = request.amount();
            CraftingPlan best = null;
            BigInteger step = BigInteger.ONE;
            boolean expanding = true;
            while (lower.add(BigInteger.ONE).compareTo(upper) < 0) {
                if (Thread.interrupted()) {
                    throw new InterruptedException();
                }
                BigInteger trial = expanding ? lower.add(step) : lower.add(upper).shiftRight(1);
                if (trial.compareTo(upper) >= 0) {
                    expanding = false;
                    continue;
                }
                var plan = appliedenhancements$probeExactAmount(
                        calculation, amount, new AelisExactRequest(trial), original);
                if (plan != null) {
                    lower = trial;
                    best = plan;
                    if (expanding) {
                        step = step.shiftLeft(1);
                    }
                } else if (appliedenhancements$exactProbeShortage) {
                    upper = trial;
                    expanding = false;
                } else {
                    // A fallback or an inexact result cannot shrink the search range.
                    break;
                }
            }
            if (best != null) {
                return best;
            }
        } finally {
            appliedenhancements$probingExactPartial = false;
            appliedenhancements$exactProbeShortage = false;
        }

        // The host searches strictly below its original amount. Try the boundary
        // itself before handing back to its long search and full missing report.
        try (var scope = new ExactRequestScope(new AelisExactRequest(BigInteger.valueOf(amount)))) {
            return original.call(calculation, simulation, amount);
        }
    }

    @Unique
    private CraftingPlan appliedenhancements$probeExactAmount(CraftingCalculation calculation,
            long projection, AelisExactRequest request, Operation<CraftingPlan> original)
            throws InterruptedException {
        appliedenhancements$exactProbeShortage = false;
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        try (var scope = new ExactRequestScope(request)) {
            var plan = original.call(calculation, false, projection);
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            if (plan != null && (plan.simulation()
                    || !getOutput().equals(plan.finalOutput().what())
                    || !request.amount().equals(AelisExactCraftingPlanApi.getFinalOutputAmount(plan)))) {
                appliedenhancements$exactProbeShortage = false;
                return null;
            }
            return plan;
        }
    }

    @WrapMethod(method = "runCraftAttempt")
    private CraftingPlan appliedenhancements$exactAttempt(boolean simulation, long amount,
            Operation<CraftingPlan> original) throws InterruptedException {
        var request = ExactRequestScope.current();
        if (request == null && (appliedenhancements$submittedExactAmount == null || amount != requestedAmount)) {
            return original.call(simulation, amount);
        }
        try (var scope = request != null ? new ExactRequestScope(request.attempt(amount, requestedAmount))
                : ExactRequestScope.submitted(tree, appliedenhancements$submittedExactAmount)) {
            return original.call(simulation, amount);
        }
    }

    @WrapOperation(method = "runCraftAttempt", at = @At(value = "INVOKE",
            target = "Lappeng/crafting/CraftingTreeNode;request(Lappeng/crafting/inv/CraftingSimulationState;JLappeng/api/stacks/KeyCounter;)V"))
    private void molecularmanipulator$aggregateSafeRecipeTree(CraftingTreeNode tree,
            CraftingSimulationState inventory, long requestedAmount, KeyCounter containerItems,
            Operation<Void> original) throws CraftBranchFailure, InterruptedException {
        molecularmanipulator$aelisNodeCount = -1;
        molecularmanipulator$calculationPath = AelisCalculationPath.AE2_NATIVE;
        var progress = molecularmanipulator$calculationProgress;

        if (!appliedenhancements$useAelis || containerItems != null) {
            original.call(tree, inventory, requestedAmount, containerItems);
            return;
        }

        var session = molecularmanipulator$aelisSession;
        if (session == null) {
            session = AelisCraftingPlanner.createConfigured(
                    this::handlePausing,
                    molecularmanipulator$createProgressListener(progress),
                    molecularmanipulator$craftingService);
            molecularmanipulator$aelisSession = session;
        }

        if (progress != null) {
            progress.beginAelisCompilation();
        }

        KeyCounter missingItems = getMissingItems();
        var result = session.tryExecute(
                tree, inventory, requestedAmount, isSimulation(), missingItems);
        if (!result.applied() && Thread.interrupted()) {
            throw new InterruptedException();
        }
        if (result.branchFailure() != null) {
            if (appliedenhancements$probingExactPartial) {
                appliedenhancements$exactProbeShortage = true;
            }
            throw result.branchFailure();
        }
        if (result.applied()) {
            molecularmanipulator$calculationPath = AelisCalculationPath.AELIS;
            if (!result.nativeNodeCount()) {
                molecularmanipulator$aelisNodeCount = Math.min(
                        result.logicalNodeCount(), Long.MAX_VALUE / 8);
            }
            return;
        }

        if (appliedenhancements$probingExactPartial) {
            // Let AE2 end the attempt without treating its long projection as exact.
            throw new CraftBranchFailure(getOutput(), requestedAmount);
        }
        if (progress != null) progress.beginCompatibility();
        var exact = ExactRequestScope.current();
        var submission = ExactRequestScope.matchingSubmission(tree, requestedAmount);
        if (submission != null) exact = submission.request();
        if (exact != null && exact.amount().bitLength() > 63) {
            throw new ArithmeticException("Exact crafting quantity exceeds compatibility range: " + exact.amount());
        }
        if (com.github.appliedenhancements.crafting.aelis.AelisDynamicPatterns.requiresNativeFallback(
                session, result.fallbackReason(), molecularmanipulator$craftingService, tree)) {
            com.github.appliedenhancements.crafting.aelis.AelisDynamicPatterns
                    .clearBuiltDynamicRequestProcesses(tree);
            original.call(tree, inventory, requestedAmount, containerItems);
        } else {
            com.github.appliedenhancements.crafting.aelis.AelisCompatibilityExecutor.request(
                    tree, inventory, requestedAmount, containerItems);
        }
        molecularmanipulator$calculationPath = AelisCalculationPath.AE2_FALLBACK;
    }

    @Unique
    private static AelisCraftingPlanner.ProgressListener
            molecularmanipulator$createProgressListener(
            CraftingCalculationProgressHandle progress) {
        if (progress == null) {
            return AelisCraftingPlanner.ProgressListener.NONE;
        }
        return new AelisCraftingPlanner.ProgressListener() {
            @Override
            public void compilationStarted() {
                progress.beginAelisCompilation();
            }

            @Override
            public void nodeDiscovered() {
                progress.nodeDiscovered();
            }

            @Override
            public void compilationStep() {
                progress.workStep();
            }

            @Override
            public void executionStarted(long totalUnits) {
                progress.beginAelisExecution(totalUnits);
            }

            @Override
            public void executionStep() {
                progress.executionStep();
            }
        };
    }

    @Inject(method = "runCraftAttempt", at = @At("RETURN"))
    private void molecularmanipulator$attachCalculationPath(
            boolean simulation, long amount,
            CallbackInfoReturnable<CraftingPlan> callback) {
        var submitted = ExactRequestScope.appliedSubmission();
        var path = submitted != null ? AelisCalculationPath.AELIS : molecularmanipulator$calculationPath;
        if (!path.isAelisAttempt()) return;
        var plan = callback.getReturnValue();
        if ((Object) plan instanceof AelisCalculationPathCarrier carrier) {
            // An external API caller may already have attached the actual path.
            if (carrier.molecularmanipulator$getCalculationPath() != AelisCalculationPath.AELIS) {
                carrier.molecularmanipulator$setCalculationPath(path);
            }
        }
        if (path != AelisCalculationPath.AELIS) return;
        var exact = submitted != null ? submitted : ExactRequestScope.current();
        if (exact != null && plan != null && plan.finalOutput().amount() == exact.projection()
                && (Object) plan instanceof AelisBigIntegerCraftAmountsCarrier carrier) {
            carrier.appliedenhancements$setBigIntegerFinalAmount(exact.amount());
        }
    }

    @Inject(method = "runCraftAttempt", at = @At("HEAD"))
    private void molecularmanipulator$beginCraftAttempt(
            boolean simulation, long amount,
            CallbackInfoReturnable<CraftingPlan> callback) {
        aelis$compatibilitySteps = 0;
        var progress = molecularmanipulator$calculationProgress;
        if (progress != null) {
            progress.beginAttempt(simulation);
        }
    }

    @WrapOperation(method = "runCraftAttempt", at = @At(value = "INVOKE",
            target = "Lappeng/crafting/inv/CraftingSimulationState;buildCraftingPlan(Lappeng/crafting/inv/CraftingSimulationState;Lappeng/crafting/CraftingCalculation;J)Lappeng/crafting/CraftingPlan;"))
    private CraftingPlan molecularmanipulator$trackPlanBuilding(
            CraftingSimulationState inventory,
            CraftingCalculation calculation,
            long amount,
            Operation<CraftingPlan> original) {
        var progress = molecularmanipulator$calculationProgress;
        if (progress != null) {
            progress.beginBuildingPlan();
        }
        return original.call(inventory, calculation, amount);
    }

    @WrapOperation(method = "runCraftAttempt", at = @At(value = "INVOKE",
            target = "Lappeng/crafting/CraftingTreeNode;getNodeCount()J"))
    private long molecularmanipulator$useAggregatedNodeCount(CraftingTreeNode tree,
            Operation<Long> original) {
        return molecularmanipulator$aelisNodeCount >= 0
                ? molecularmanipulator$aelisNodeCount
                : original.call(tree);
    }
}
