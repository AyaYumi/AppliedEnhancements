package com.appliedenhancements.mixin;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.crafting.ICraftingRequester;
import appeng.api.networking.crafting.ICraftingService;
import appeng.api.networking.crafting.ICraftingSimulationRequester;
import appeng.api.networking.crafting.ICraftingSubmitResult;
import appeng.api.networking.security.IActionHost;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.me.helpers.PlayerSource;
import appeng.menu.me.crafting.CraftConfirmMenu;
import com.appliedenhancements.api.AelisCraftingRequest;
import com.appliedenhancements.api.AelisExactRequest;
import com.appliedenhancements.ae2.GridPlanningMenu;
import com.appliedenhancements.network.AelisCyclePreviewPayload;
import com.appliedenhancements.network.AelisPlanGraphPayload;
import com.appliedenhancements.network.AelisPlanGraphRequest;
import com.appliedenhancements.plan.AelisCyclePreview;
import com.appliedenhancements.plan.AelisPlanGraph;
import com.appliedenhancements.runtime.AelisCyclePreviewBuilder;
import com.appliedenhancements.runtime.AelisPlanGraphBuilder;
import com.appliedenhancements.runtime.CraftingSubmissionScope;
import com.appliedenhancements.Config;
import com.appliedenhancements.runtime.CraftingProgressSnapshotOrder;
import com.appliedenhancements.runtime.CraftingProgressTaskBinding;
import com.appliedenhancements.runtime.ManualCraftingInventoryLock;
import com.github.appliedenhancements.integration.ae2.CraftingCalculationProgressHandle;
import com.github.appliedenhancements.integration.ae2.CraftingCalculationProgressMenuBridge;
import com.github.appliedenhancements.integration.ae2.CraftingCalculationProgressPhase;
import com.github.appliedenhancements.integration.ae2.CraftingCalculationProgressSnapshot;
import com.github.appliedenhancements.integration.ae2.AelisCalculationPath;
import com.github.appliedenhancements.integration.ae2.AelisCalculationPathCarrier;
import com.github.appliedenhancements.integration.ae2.AelisBigIntegerCraftAmountsCarrier;
import com.github.appliedenhancements.integration.ae2.AelisCalculationPathMenuBridge;
import com.github.appliedenhancements.integration.ae2.AelisCyclicCraftAmountsCarrier;
import com.github.appliedenhancements.network.CraftingCalculationPathPayload;
import com.github.appliedenhancements.network.CraftingCalculationProgressPayload;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Objects;
import java.util.Map;
import java.math.BigInteger;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

@Mixin(value = CraftConfirmMenu.class, remap = false, priority = 900)
public abstract class CraftConfirmMenuMixin implements CraftingCalculationProgressMenuBridge,
        AelisCalculationPathMenuBridge,
        com.appliedenhancements.ae2.ForceCraftingMenuBridge,
        com.appliedenhancements.ae2.AelisPlanGraphMenuBridge {
    @Unique private AelisPlanGraph appliedenhancements$planGraph;
    @Unique private AelisPlanGraph appliedenhancements$cachedGraph;
    @Unique private AelisCyclePreview appliedenhancements$cyclePreview;
    @Unique private AelisCyclePreview appliedenhancements$cachedCyclePreview;
    @Unique private ICraftingPlan appliedenhancements$graphSource;
    @Unique private appeng.menu.me.crafting.CraftingPlanSummary appliedenhancements$graphBinding;
    @Unique private int appliedenhancements$graphRequest;
    @Unique private AelisPlanGraphPayload.Assembly appliedenhancements$graphAssembly;
    @Unique private byte[] appliedenhancements$graphData;
    @Unique private int appliedenhancements$graphOffset;
    @Unique private int appliedenhancements$graphSendRequest;

    @Override
    public AelisPlanGraph appliedenhancements$getPlanGraph() {
        if (appliedenhancements$graphBinding != this.plan) {
            appliedenhancements$graphAssembly = null;
            return null;
        }
        return appliedenhancements$planGraph;
    }

    @Override
    public AelisCyclePreview appliedenhancements$getCyclePreview() {
        if (appliedenhancements$graphBinding != this.plan) return null;
        return appliedenhancements$cyclePreview;
    }

    @Override
    public void appliedenhancements$requestPlanGraph() {
        var menu = (CraftConfirmMenu) (Object) this;
        if (!menu.isClientSide() || this.plan == null) return;
        appliedenhancements$graphBinding = this.plan;
        appliedenhancements$planGraph = null;
        appliedenhancements$cyclePreview = null;
        appliedenhancements$graphAssembly = null;
        appliedenhancements$graphRequest = appliedenhancements$graphRequest == Integer.MAX_VALUE
                ? 1 : appliedenhancements$graphRequest + 1;
        PacketDistributor.sendToServer(new AelisPlanGraphRequest(menu.containerId, appliedenhancements$graphRequest));
    }

    @Override
    public void appliedenhancements$acceptPlanGraph(int request, AelisPlanGraph graph) {
        var menu = (CraftConfirmMenu) (Object) this;
        if (menu.isClientSide() && request == appliedenhancements$graphRequest
                && this.plan != null && appliedenhancements$graphBinding == this.plan) {
            appliedenhancements$graphAssembly = null;
            appliedenhancements$planGraph = graph;
        }
    }

    @Override
    public void appliedenhancements$acceptCyclePreview(int request, AelisCyclePreview preview) {
        var menu = (CraftConfirmMenu) (Object) this;
        if (menu.isClientSide() && request == appliedenhancements$graphRequest
                && this.plan != null && appliedenhancements$graphBinding == this.plan) {
            appliedenhancements$cyclePreview = preview;
        }
    }

    @Override
    public byte[] appliedenhancements$acceptPlanGraphPart(AelisPlanGraphPayload.Part part) {
        var menu = (CraftConfirmMenu) (Object) this;
        if (!menu.isClientSide() || part.containerId() != menu.containerId
                || part.request() != appliedenhancements$graphRequest || this.plan == null
                || appliedenhancements$graphBinding != this.plan || appliedenhancements$planGraph != null) return null;
        if (appliedenhancements$graphAssembly == null) {
            if (part.offset() != 0) return null;
            appliedenhancements$graphAssembly = new AelisPlanGraphPayload.Assembly(part);
        }
        try {
            var data = appliedenhancements$graphAssembly.append(part);
            if (data != null) appliedenhancements$graphAssembly = null;
            return data;
        } catch (RuntimeException failure) {
            appliedenhancements$graphAssembly = null;
            throw failure;
        }
    }

    @Override
    public void appliedenhancements$sendPlanGraph(int request) {
        var menu = (CraftConfirmMenu) (Object) this;
        if (!(menu.getPlayer() instanceof ServerPlayer player) || player.containerMenu != menu
                || !menu.stillValid(player) || this.result == null
                || !appliedenhancements$resolveCalculationPath(this.result).isAelisAttempt()) return;
        if (appliedenhancements$graphSource == this.result && appliedenhancements$graphSendRequest == request) return;
        if (appliedenhancements$graphSource != this.result) {
            appliedenhancements$graphSource = this.result;
            appliedenhancements$cachedGraph = null;
            appliedenhancements$cachedCyclePreview = null;
        }
        appliedenhancements$graphData = null;
        appliedenhancements$graphOffset = 0;
        appliedenhancements$graphSendRequest = request;
        AelisPlanGraphPayload packet;
        byte[] data;
        try {
            if (appliedenhancements$cachedGraph == null) {
                appliedenhancements$cachedGraph = AelisPlanGraphBuilder.build(this.result);
            }
            packet = new AelisPlanGraphPayload(menu.containerId, request, appliedenhancements$cachedGraph);
            data = packet.encodeForTransfer(player.registryAccess(), player.connection.getConnectionType());
        } catch (RuntimeException | LinkageError unavailable) {
            appliedenhancements$cachedGraph = new AelisPlanGraph(java.util.List.of(), java.util.List.of(), -1, false);
            packet = new AelisPlanGraphPayload(menu.containerId, request, appliedenhancements$cachedGraph);
            data = null;
            com.appliedenhancements.runtime.AelisPlanningLog.warning("plan_graph",
                    "Could not read the optional crafting dependency graph; original plan retained", unavailable);
        }
        if (player.connection.hasChannel(AelisCyclePreviewPayload.TYPE)) {
            try {
                if (appliedenhancements$cachedCyclePreview == null) {
                    appliedenhancements$cachedCyclePreview = AelisCyclePreviewBuilder.build(this.result);
                }
                if (!appliedenhancements$cachedCyclePreview.isEmpty()) {
                    PacketDistributor.sendToPlayer(player, new AelisCyclePreviewPayload(
                            menu.containerId, request, appliedenhancements$cachedCyclePreview));
                }
            } catch (RuntimeException | LinkageError unavailable) {
                com.appliedenhancements.runtime.AelisPlanningLog.warning("cycle_preview",
                        "Could not build or send optional cycle preview; dependency graph retained", unavailable);
            }
        }
        if (data != null) {
            if (!player.connection.hasChannel(AelisPlanGraphPayload.Part.TYPE)
                    && (data.length > AelisPlanGraphPayload.MAX_DIRECT_BYTES
                    || packet.graph().keys().size() > 512 || packet.graph().edges().size() > 2048)) {
                // Peers predating the optional part channel retain their original graph bounds.
                packet = new AelisPlanGraphPayload(menu.containerId, request,
                        new AelisPlanGraph(java.util.List.of(), java.util.List.of(), -1, false));
            } else if (data.length > AelisPlanGraphPayload.MAX_DIRECT_BYTES) {
                appliedenhancements$graphData = data;
                return;
            }
        }
        PacketDistributor.sendToPlayer(player, packet);
    }

    @Inject(method = "broadcastChanges", at = @At("RETURN"))
    private void appliedenhancements$streamPlanGraph(CallbackInfo callback) {
        var data = appliedenhancements$graphData;
        if (data == null) return;
        var menu = (CraftConfirmMenu) (Object) this;
        if (!(menu.getPlayer() instanceof ServerPlayer player) || player.containerMenu != menu
                || !menu.stillValid(player) || this.result == null || appliedenhancements$graphSource != this.result) {
            appliedenhancements$graphData = null;
            return;
        }
        // One part per menu tick keeps even incompressible component data below the frame limit.
        int offset = appliedenhancements$graphOffset;
        int end = Math.min(data.length, offset + AelisPlanGraphPayload.PART_BYTES);
        PacketDistributor.sendToPlayer(player, new AelisPlanGraphPayload.Part(menu.containerId,
                appliedenhancements$graphSendRequest, data.length, offset, java.util.Arrays.copyOfRange(data, offset, end)));
        appliedenhancements$graphOffset = end;
        if (end == data.length) appliedenhancements$graphData = null;
    }

    @Inject(method = "removed", at = @At("HEAD"))
    private void appliedenhancements$discardGraphTransfer(net.minecraft.world.entity.player.Player player,
            CallbackInfo callback) {
        appliedenhancements$graphData = null;
        appliedenhancements$graphAssembly = null;
        appliedenhancements$cachedGraph = null;
        appliedenhancements$cachedCyclePreview = null;
        appliedenhancements$graphSource = null;
    }
    @Unique
    private static final AtomicLong appliedenhancements$nextProgressGeneration = new AtomicLong();

    @Shadow private Future<ICraftingPlan> job;
    @Shadow private AEKey whatToCraft;
    @Shadow private int amount;
    @Shadow
    private ICraftingPlan result;

    @Shadow
    private appeng.menu.me.crafting.CraftingPlanSummary plan;

    @Unique private AelisCraftingRequest appliedenhancements$submittedQuantity;

    @Unique
    private final CraftingProgressTaskBinding appliedenhancements$progressBinding =
            new CraftingProgressTaskBinding();

    @Unique
    private CraftingCalculationProgressSnapshot appliedenhancements$calculationProgress =
            CraftingCalculationProgressSnapshot.idle();

    @Unique
    private boolean appliedenhancements$hasPlanned;

    @Unique
    private long appliedenhancements$progressRevision;

    @Unique
    private long appliedenhancements$lastProgressSyncTick = Long.MIN_VALUE;

    @Unique
    private CraftingCalculationProgressPhase appliedenhancements$terminalPhaseSent;

    @Unique
    private AelisCalculationPath appliedenhancements$calculationPath = AelisCalculationPath.AE2_NATIVE;

    @Unique
    private Map<AEKey, Long> appliedenhancements$cyclicCraftAmounts = Map.of();
    @Unique private Map<AEKey, BigInteger> appliedenhancements$bigIntegerCyclicCraftAmounts = Map.of();
    @Override public Map<AEKey, BigInteger> appliedenhancements$getBigIntegerCyclicCraftAmounts() {
        return appliedenhancements$bigIntegerCyclicCraftAmounts;
    }
    @Override public void appliedenhancements$setBigIntegerCyclicCraftAmounts(Map<AEKey, BigInteger> amounts) {
        appliedenhancements$bigIntegerCyclicCraftAmounts =
                com.github.appliedenhancements.crafting.aelis.AelisCyclicCraftingAmounts.exactAmounts(
                        appliedenhancements$cyclicCraftAmounts, amounts);
    }

    @Unique
    private Map<AEKey, BigInteger> appliedenhancements$bigIntegerCraftAmounts = Map.of();
    @Unique private Map<AEKey, BigInteger> appliedenhancements$bigIntegerMissingAmounts = Map.of();
    @Unique private Map<AEKey, BigInteger> appliedenhancements$bigIntegerStoredAmounts = Map.of();
    @Unique private BigInteger appliedenhancements$bigIntegerBytes;
    @Unique private BigInteger appliedenhancements$bigIntegerFinalAmount;
    @Override public BigInteger appliedenhancements$getBigIntegerFinalAmount() { return appliedenhancements$bigIntegerFinalAmount; }
    @Override public void appliedenhancements$setBigIntegerFinalAmount(BigInteger value) { appliedenhancements$bigIntegerFinalAmount = value; }
    @Override public BigInteger appliedenhancements$getBigIntegerBytes() { return appliedenhancements$bigIntegerBytes; }
    @Override public void appliedenhancements$setBigIntegerBytes(BigInteger bytes) { appliedenhancements$bigIntegerBytes = bytes; }
    @Override public Map<AEKey, BigInteger> appliedenhancements$getBigIntegerStoredAmounts() {
        return appliedenhancements$bigIntegerStoredAmounts;
    }
    @Override public void appliedenhancements$setBigIntegerStoredAmounts(Map<AEKey, BigInteger> amounts) {
        appliedenhancements$bigIntegerStoredAmounts = Map.copyOf(amounts);
    }

    @Override public Map<AEKey, BigInteger> appliedenhancements$getBigIntegerMissingAmounts() {
        return appliedenhancements$bigIntegerMissingAmounts;
    }

    @Override public void appliedenhancements$setBigIntegerMissingAmounts(Map<AEKey, BigInteger> amounts) {
        appliedenhancements$bigIntegerMissingAmounts = Map.copyOf(amounts);
    }

    @Unique
    private ManualCraftingInventoryLock.Reservation appliedenhancements$inventoryReservation;

    @Unique
    private ICraftingPlan appliedenhancements$reservedPlan;

    @Unique
    private int appliedenhancements$reservationConflictReplans;

    @Unique
    private boolean appliedenhancements$replanningAfterReservationConflict;

    @Override
    public AelisCalculationPath molecularmanipulator$getCalculationPath() {
        return appliedenhancements$calculationPath;
    }

    @Override
    public void molecularmanipulator$setCalculationPath(AelisCalculationPath path) {
        appliedenhancements$calculationPath = java.util.Objects.requireNonNull(path, "path");
    }

    @Override
    public Map<AEKey, Long> appliedenhancements$getCyclicCraftAmounts() {
        return appliedenhancements$cyclicCraftAmounts;
    }

    @Override
    public void appliedenhancements$setCyclicCraftAmounts(Map<AEKey, Long> amounts) {
        appliedenhancements$cyclicCraftAmounts = Map.copyOf(
                Objects.requireNonNull(amounts, "amounts"));
        appliedenhancements$bigIntegerCyclicCraftAmounts =
                com.github.appliedenhancements.crafting.aelis.AelisCyclicCraftingAmounts.exactAmounts(
                        appliedenhancements$cyclicCraftAmounts, Map.of());
    }

    @Override
    public Map<AEKey, BigInteger> appliedenhancements$getBigIntegerCraftAmounts() {
        return appliedenhancements$bigIntegerCraftAmounts;
    }

    @Override
    public void appliedenhancements$setBigIntegerCraftAmounts(
            Map<AEKey, BigInteger> amounts) {
        appliedenhancements$bigIntegerCraftAmounts = Map.copyOf(
                Objects.requireNonNull(amounts, "amounts"));
    }

    @Override
    public CraftingCalculationProgressSnapshot molecularmanipulator$getCalculationProgress() {
        return appliedenhancements$calculationProgress;
    }

    @Override
    public void molecularmanipulator$resetCalculationProgress() {
        appliedenhancements$calculationProgress = CraftingCalculationProgressSnapshot.idle();
    }

    @Override
    public boolean molecularmanipulator$acceptCalculationProgress(
            CraftingCalculationProgressSnapshot snapshot) {
        if (snapshot == null) {
            return false;
        }

        var current = appliedenhancements$calculationProgress;
        if (!CraftingProgressSnapshotOrder.isNewer(current, snapshot)) {
            return false;
        }
        boolean newGeneration = CraftingProgressSnapshotOrder.startsNewGeneration(
                current, snapshot);
        appliedenhancements$calculationProgress = snapshot;
        if (newGeneration) {
            appliedenhancements$clearDisplayedPlan();
        }
        return true;
    }

    @Unique
    private CraftingCalculationProgressHandle appliedenhancements$startProgressTask(
            boolean progressDisplayEnabled) {
        return appliedenhancements$beginTask(null);
    }

    @Unique
    private CraftingCalculationProgressHandle appliedenhancements$beginTask(CraftingCalculationProgressHandle received) {
        long generation = appliedenhancements$nextProgressGeneration.incrementAndGet();
        if (generation <= 0) {
            appliedenhancements$nextProgressGeneration.set(1);
            generation = 1;
        }
        var progress = received == null ? new CraftingCalculationProgressHandle(generation) : received;
        if (received != null) received.received(generation);
        appliedenhancements$progressBinding.begin(progress);
        appliedenhancements$progressRevision = 1;
        var menu = (CraftConfirmMenu) (Object) this;
        boolean replacingPlan = appliedenhancements$hasPlanned;
        appliedenhancements$hasPlanned = true;
        if (replacingPlan && menu.getPlayer() instanceof ServerPlayer player && player.containerMenu == menu) {
            // Invalidate the previous summary before any replacement metadata is sent.
            var started = new CraftingCalculationProgressSnapshot(generation, appliedenhancements$progressRevision,
                    CraftingCalculationProgressPhase.QUEUED, AelisCalculationPath.AE2_NATIVE,
                    0, 0, 0, -1, 0, 0, false);
            PacketDistributor.sendToPlayer(player, new CraftingCalculationProgressPayload(menu.containerId, started));
        }
        appliedenhancements$lastProgressSyncTick = Long.MIN_VALUE;
        appliedenhancements$terminalPhaseSent = null;
        appliedenhancements$calculationPath = AelisCalculationPath.AE2_NATIVE;
        return progress;
    }

    @Unique
    private void appliedenhancements$cancelProgress() {
        appliedenhancements$progressBinding.clear();
    }

    /**
     * Clears the plan displayed by this confirmation menu without calling
     * {@code CraftConfirmMenu#setPlan(CraftingPlanSummary)} with {@code null}.
     *
     * <p>Third-party mixins may inject into {@code setPlan} and dereference its
     * argument, for example AE2 Crafting Time 1.2.5 iterates
     * {@code plan.getEntries()} without a null check. Passing {@code null} makes
     * such a listener throw while the menu is about to start planning, which
     * aborts the whole plan request (the exception is swallowed by the packet
     * handler) and leaves the screen on "calculating" forever. Writing the field
     * keeps AE2's own behaviour while skipping those listeners.</p>
     */
    @Unique
    private void appliedenhancements$clearDisplayedPlan() {
        this.plan = null;
        appliedenhancements$planGraph = null;
        appliedenhancements$graphBinding = null;
        appliedenhancements$graphSource = null;
        appliedenhancements$cachedGraph = null;
        appliedenhancements$graphData = null;
        appliedenhancements$graphAssembly = null;
        appliedenhancements$calculationPath = AelisCalculationPath.AE2_NATIVE;
        appliedenhancements$cyclicCraftAmounts = Map.of();
        appliedenhancements$bigIntegerCyclicCraftAmounts = Map.of();
        appliedenhancements$bigIntegerCraftAmounts = Map.of();
        appliedenhancements$bigIntegerMissingAmounts = Map.of();
        appliedenhancements$bigIntegerStoredAmounts = Map.of();
        appliedenhancements$bigIntegerBytes = null;
        appliedenhancements$bigIntegerFinalAmount = null;
    }


    @Inject(method = "planJob", at = @At("HEAD"))
    private void appliedenhancements$cancelProgressBeforePlan(
            AEKey what, int amount, CalculationStrategy strategy,
            CallbackInfoReturnable<Boolean> callback) {
        if (!((CraftConfirmMenu) (Object) this).isClientSide()) {
            var submitted = CraftingSubmissionScope.request();
            appliedenhancements$submittedQuantity = submitted != null && submitted.output().equals(what)
                    && submitted.amount().min(BigInteger.valueOf(Integer.MAX_VALUE)).intValueExact() == amount
                    ? new AelisCraftingRequest(what, submitted.amount(), strategy) : null;
            if (!appliedenhancements$replanningAfterReservationConflict) {
                appliedenhancements$reservationConflictReplans = 0;
            }
            appliedenhancements$hasPlanned |= this.plan != null;
            appliedenhancements$clearDisplayedPlan();
            appliedenhancements$releaseInventoryReservation();
            appliedenhancements$cancelProgress();
        }
    }

    @WrapOperation(method = "planJob", at = @At(value = "INVOKE",
            target = "Lappeng/api/networking/crafting/ICraftingService;beginCraftingCalculation(Lnet/minecraft/world/level/Level;Lappeng/api/networking/crafting/ICraftingSimulationRequester;Lappeng/api/stacks/AEKey;JLappeng/api/networking/crafting/CalculationStrategy;)Ljava/util/concurrent/Future;"))
    private Future<ICraftingPlan> appliedenhancements$trackCalculationProgress(
            ICraftingService craftingService,
            Level level,
            ICraftingSimulationRequester requester,
            AEKey what,
            long amount,
            CalculationStrategy strategy,
            Operation<Future<ICraftingPlan>> original) {
        var progress = appliedenhancements$startProgressTask(Config.ENABLE_PROGRESS_DISPLAY.get());
        progress.requested(what, appliedenhancements$submittedQuantity == null
                ? BigInteger.valueOf(amount) : appliedenhancements$submittedQuantity.amount());
        long submittedAmount = appliedenhancements$submittedQuantity == null ? amount
                : new AelisExactRequest(appliedenhancements$submittedQuantity.amount()).projection();
        try (var quantity = CraftingSubmissionScope.withRequest(appliedenhancements$submittedQuantity);
                var tracking = CraftingSubmissionScope.withProgress(progress)) {
            var future = original.call(craftingService, level, requester, what, submittedAmount, strategy);
            progress.bind(future);
            return future;
        } catch (RuntimeException | Error failure) {
            appliedenhancements$submissionFailed(progress, failure);
            throw failure;
        }
    }

    @Unique
    private void appliedenhancements$submissionFailed(CraftingCalculationProgressHandle progress, Throwable failure) {
        progress.deliveryFailed(failure);
        var menu = (CraftConfirmMenu) (Object) this;
        if (menu.getPlayer() instanceof ServerPlayer player) {
            appliedenhancements$sendCalculationProgress(player, menu);
            player.sendSystemMessage(Component.translatable("gui.appliedenhancements.plan.failed"));
            menu.setValidMenu(false);
        }
    }

    @org.spongepowered.asm.mixin.Dynamic
    @WrapMethod(method = "data_energistics$planJob(Lappeng/api/stacks/AEKey;JLappeng/api/networking/crafting/CalculationStrategy;)Z", require = 0)
    private boolean appliedenhancements$dataJob(AEKey key, long count, CalculationStrategy strategy,
            Operation<Boolean> original) {
        return appliedenhancements$dataSubmission(key, BigInteger.valueOf(count), () -> original.call(key, count, strategy));
    }

    @org.spongepowered.asm.mixin.Dynamic
    @WrapMethod(method = "data_energistics$planJob(Lappeng/api/stacks/AEKey;Ljava/math/BigInteger;Lappeng/api/networking/crafting/CalculationStrategy;)Z", require = 0)
    private boolean appliedenhancements$dataExactJob(AEKey key, BigInteger count, CalculationStrategy strategy,
            Operation<Boolean> original) {
        return appliedenhancements$dataSubmission(key, count, () -> original.call(key, count, strategy));
    }

    @Unique
    private boolean appliedenhancements$dataSubmission(AEKey key, BigInteger count, java.util.function.BooleanSupplier submit) {
        appliedenhancements$submittedQuantity = null;
        appliedenhancements$releaseInventoryReservation();
        appliedenhancements$clearDisplayedPlan();
        var progress = appliedenhancements$startProgressTask(Config.ENABLE_PROGRESS_DISPLAY.get());
        progress.requested(key, count);
        try (var scope = CraftingSubmissionScope.withProgress(progress)) {
            boolean accepted = submit.getAsBoolean();
            if (accepted) progress.bind(job);
            else progress.cancel();
            return accepted;
        } catch (RuntimeException | Error failure) {
            appliedenhancements$submissionFailed(progress, failure);
            throw failure;
        }
    }

    @Inject(method = "setJob", at = @At("HEAD"))
    private void appliedenhancements$receiveJob(Future<ICraftingPlan> incoming, CallbackInfo callback) {
        if (((CraftConfirmMenu) (Object) this).isClientSide()) return;
        var current = appliedenhancements$progressBinding.currentProgress();
        if (current != null && current.owns(incoming)) return;
        if (incoming == null) {
            appliedenhancements$cancelProgress();
            return;
        }
        appliedenhancements$releaseInventoryReservation();
        appliedenhancements$clearDisplayedPlan();
        this.result = null;
        var received = CraftingSubmissionScope.claim(incoming);
        var progress = appliedenhancements$beginTask(received);
        if (received == null) progress.requested(whatToCraft, BigInteger.valueOf(amount));
        progress.bind(incoming);
    }

    @org.spongepowered.asm.mixin.injection.ModifyArg(method = "broadcastChanges", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/player/Player;sendSystemMessage(Lnet/minecraft/network/chat/Component;)V"))
    private Component appliedenhancements$planFailed(Component message,
            @com.llamalad7.mixinextras.sugar.Local Throwable failure) {
        var progress = appliedenhancements$progressBinding.currentProgress();
        if (progress == null || !progress.owns(job)) return message;
        var menu = (CraftConfirmMenu) (Object) this;
        boolean cancelled = job.isCancelled();
        if (cancelled) progress.cancel();
        else progress.deliveryFailed(failure);
        appliedenhancements$clearDisplayedPlan();
        if (menu.getPlayer() instanceof ServerPlayer player) appliedenhancements$sendCalculationProgress(player, menu);
        return Component.translatable(cancelled ? "gui.appliedenhancements.plan.cancelled" : "gui.appliedenhancements.plan.failed");
    }

    @WrapMethod(method = "replan")
    private void appliedenhancements$admitExactReplan(Operation<Void> original) {
        var menu = (CraftConfirmMenu) (Object) this;
        if (appliedenhancements$submittedQuantity != null && menu.getPlayer() instanceof ServerPlayer player
                && !GridPlanningMenu.enabled(menu)) {
            // The host only saved an int projection. Reject the new calculation, not the existing plan.
            // Leave the failed-submit dialog so the previous confirmed plan can still be viewed or retried.
            menu.clearError();
            player.displayClientMessage(Component.translatable("appliedenhancements.error.aelis.replan_disabled"), true);
            return;
        }
        try (var quantity = CraftingSubmissionScope.withRequest(appliedenhancements$submittedQuantity)) {
            original.call();
        }
    }

    @WrapMethod(method = "goBack")
    private void appliedenhancements$keepSubmittedQuantity(Operation<Void> original) {
        if (appliedenhancements$submittedQuantity != null && !GridPlanningMenu.enabled(this)) {
            var menu = (CraftConfirmMenu) (Object) this;
            if (!menu.isClientSide()) {
                // Do not prefill a new native order with the truncated value of the disabled exact request.
                menu.getHost().returnToMainMenu(menu.getPlayer(), menu);
                return;
            }
        }
        try (var quantity = CraftingSubmissionScope.withRequest(appliedenhancements$submittedQuantity)) {
            original.call();
        }
    }

    @Unique
    private AelisCalculationPath appliedenhancements$resolveCalculationPath(ICraftingPlan plan) {
        AelisCalculationPath carriedPath = plan instanceof AelisCalculationPathCarrier carrier
                ? carrier.molecularmanipulator$getCalculationPath()
                : null;
        return carriedPath != null && carriedPath.isAelisAttempt() ? carriedPath : AelisCalculationPath.AE2_NATIVE;
    }

    @Inject(method = "broadcastChanges", at = @At(value = "INVOKE",
            target = "Lappeng/menu/me/crafting/CraftConfirmMenu;sendPacketToClient(Lappeng/core/network/ClientboundPacket;)V"))
    private void appliedenhancements$syncCalculationPath(CallbackInfo callback) {
        var menu = (CraftConfirmMenu) (Object) this;
        if (menu.isClientSide()
                || this.result == null
                || !(menu.getPlayer() instanceof ServerPlayer player)) {
            return;
        }

        // The first snapshot of a generation invalidates old metadata. Send
        // it before the replacement plan's metadata and AE2 summary packet.
        var path = appliedenhancements$resolveCalculationPath(this.result);
        var progress = appliedenhancements$progressBinding.currentProgress();
        if (progress != null && progress.owns(job)) progress.complete(path);
        appliedenhancements$sendCalculationProgress(player, menu);
        Map<AEKey, Long> cyclicCraftAmounts =
                this.result instanceof AelisCyclicCraftAmountsCarrier carrier
                        ? carrier.appliedenhancements$getCyclicCraftAmounts()
                        : Map.of();
        Map<AEKey, BigInteger> bigIntegerCyclicCraftAmounts =
                com.github.appliedenhancements.crafting.aelis.AelisCyclicCraftingAmounts.overflowingAmounts(
                        com.appliedenhancements.api.AelisCycleExecutionApi.getExactCyclicCraftAmounts(this.result));
        Map<AEKey, BigInteger> bigIntegerCraftAmounts =
                this.result instanceof AelisBigIntegerCraftAmountsCarrier carrier
                        ? carrier.appliedenhancements$getBigIntegerCraftAmounts()
                        : Map.of();
        Map<AEKey, BigInteger> bigIntegerMissingAmounts =
                this.result instanceof AelisBigIntegerCraftAmountsCarrier carrier
                        ? carrier.appliedenhancements$getBigIntegerMissingAmounts() : Map.of();
        Map<AEKey, BigInteger> bigIntegerStoredAmounts =
                this.result instanceof AelisBigIntegerCraftAmountsCarrier carrier
                        ? carrier.appliedenhancements$getBigIntegerStoredAmounts() : Map.of();
        BigInteger bigIntegerBytes = this.result instanceof AelisBigIntegerCraftAmountsCarrier carrier
                ? carrier.appliedenhancements$getBigIntegerBytes() : null;
        PacketDistributor.sendToPlayer(
                player,
                new CraftingCalculationPathPayload(
                        menu.containerId, path, cyclicCraftAmounts,
                        bigIntegerCraftAmounts, bigIntegerMissingAmounts, bigIntegerStoredAmounts, bigIntegerBytes,
                        com.appliedenhancements.api.AelisExactCraftingPlanApi.getFinalOutputAmount(result),
                        bigIntegerCyclicCraftAmounts));
        appliedenhancements$calculationPath = path;
        appliedenhancements$cyclicCraftAmounts = cyclicCraftAmounts;
        appliedenhancements$setBigIntegerCyclicCraftAmounts(bigIntegerCyclicCraftAmounts);
        appliedenhancements$bigIntegerCraftAmounts = bigIntegerCraftAmounts;
        appliedenhancements$bigIntegerMissingAmounts = bigIntegerMissingAmounts;
        appliedenhancements$bigIntegerStoredAmounts = bigIntegerStoredAmounts;
        appliedenhancements$bigIntegerBytes = bigIntegerBytes;
    }

    @Inject(method = "broadcastChanges", at = @At("RETURN"))
    private void appliedenhancements$syncCalculationProgress(CallbackInfo callback) {
        var menu = (CraftConfirmMenu) (Object) this;
        var progress = appliedenhancements$progressBinding.currentProgress();
        if (menu.isClientSide()
                || progress == null
                || !(menu.getPlayer() instanceof ServerPlayer player)) {
            return;
        }

        if (player.serverLevel().getGameTime() == appliedenhancements$lastProgressSyncTick) {
            return;
        }
        appliedenhancements$sendCalculationProgress(player, menu);
    }

    @Inject(method = "broadcastChanges", at = @At("RETURN"))
    private void appliedenhancements$reserveCompletedPlanInventory(CallbackInfo callback) {
        var menu = (CraftConfirmMenu) (Object) this;
        if (menu.isClientSide()) {
            return;
        }
        if (!ManualCraftingInventoryLock.enabled()
                || this.result != null && appliedenhancements$resolveCalculationPath(this.result) != AelisCalculationPath.AELIS) {
            appliedenhancements$releaseInventoryReservation();
            return;
        }
        // Auto-start can replace the menu before broadcastChanges returns.
        if (menu.getPlayer().containerMenu != menu || this.result == null
                || this.result == appliedenhancements$reservedPlan) {
            return;
        }
        if (!appliedenhancements$tryReserveInventory(this.result)) {
            appliedenhancements$restartAfterReservationConflict();
        }
    }

    @com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod(method = "startJob")
    private void appliedenhancements$ownReservationThroughoutStart(Operation<Void> original) {
        var reservation = this.result == appliedenhancements$reservedPlan ? appliedenhancements$inventoryReservation : null;
        if (reservation == null) { original.call(); return; }
        reservation.submit(() -> { original.call(); return null; });
    }

    @Override
    public void appliedenhancements$startForced() {
        var menu = (CraftConfirmMenu) (Object) this;
        if (menu.isClientSide()) {
            PacketDistributor.sendToServer(new com.appliedenhancements.network.ForceCraftingStartPayload(menu.containerId));
            return;
        }
        if (menu.getPlayer().containerMenu != menu || !menu.stillValid(menu.getPlayer())
                || appliedenhancements$calculationPath != AelisCalculationPath.AELIS
                || this.result == null || appliedenhancements$getCurrentGrid() == null) return;
        ICraftingPlan original = this.result;
        final ICraftingPlan forced;
        try {
            forced = com.appliedenhancements.runtime.AelisForcedPlan.prepare(original);
        } catch (ArithmeticException unsupportedAmount) {
            menu.getPlayer().displayClientMessage(Component.translatable(
                    "gui.appliedenhancements.plan.force_amount_too_large"), false);
            return;
        }
        this.result = forced;
        if (appliedenhancements$reservedPlan == original) appliedenhancements$reservedPlan = forced;
        try {
            menu.startJob();
        } finally {
            if (this.result == forced) this.result = original;
            if (appliedenhancements$reservedPlan == forced) appliedenhancements$reservedPlan = original;
        }
    }

    @WrapOperation(method = "startJob", at = @At(value = "INVOKE",
            target = "Lappeng/api/networking/crafting/ICraftingService;submitJob(Lappeng/api/networking/crafting/ICraftingPlan;Lappeng/api/networking/crafting/ICraftingRequester;Lappeng/api/networking/crafting/ICraftingCPU;ZLappeng/api/networking/security/IActionSource;)Lappeng/api/networking/crafting/ICraftingSubmitResult;"))
    private ICraftingSubmitResult appliedenhancements$submitWithReservedInventory(
            ICraftingService craftingService,
            ICraftingPlan plan,
            ICraftingRequester requester,
            ICraftingCPU target,
            boolean prioritizePower,
            IActionSource source,
            Operation<ICraftingSubmitResult> original) {
        if (!ManualCraftingInventoryLock.enabled()) {
            appliedenhancements$releaseInventoryReservation();
        }
        var reservation = plan == appliedenhancements$reservedPlan
                ? appliedenhancements$inventoryReservation
                : null;
        try {
            ICraftingSubmitResult submitResult = reservation == null
                    ? original.call(
                            craftingService, plan, requester, target, prioritizePower, source)
                    : reservation.submit(() -> original.call(
                            craftingService, plan, requester, target, prioritizePower, source));
            if (submitResult.successful()) {
                appliedenhancements$releaseInventoryReservation();
            }
            return submitResult;
        } catch (RuntimeException | Error failure) {
            appliedenhancements$releaseInventoryReservation();
            throw failure;
        }
    }

    @Unique
    private boolean appliedenhancements$tryReserveInventory(ICraftingPlan plan) {
        appliedenhancements$releaseInventoryReservation();
        IGrid grid = appliedenhancements$getCurrentGrid();
        if (grid == null || plan == null) {
            return false;
        }
        var menu = (CraftConfirmMenu) (Object) this;
        var reservation = ManualCraftingInventoryLock.tryAcquire(
                grid.getStorageService().getInventory(),
                plan.usedItems(),
                new PlayerSource(menu.getPlayer(), (IActionHost) menu.getTarget()));
        if (reservation == null) {
            return false;
        }
        appliedenhancements$inventoryReservation = reservation;
        appliedenhancements$reservedPlan = plan;
        return true;
    }

    @Unique
    private void appliedenhancements$restartAfterReservationConflict() {
        var menu = (CraftConfirmMenu) (Object) this;
        if (++appliedenhancements$reservationConflictReplans > 1) {
            if (menu.getPlayer() instanceof ServerPlayer player) {
                player.sendSystemMessage(Component.translatable(
                        "message.appliedenhancements.crafting_reservation_conflict"));
            }
            menu.goBack();
            return;
        }

        this.result = null;
        appliedenhancements$clearDisplayedPlan();
        appliedenhancements$replanningAfterReservationConflict = true;
        try {
            menu.replan();
        } finally {
            appliedenhancements$replanningAfterReservationConflict = false;
        }
    }

    @Unique
    private IGrid appliedenhancements$getCurrentGrid() {
        var menu = (CraftConfirmMenu) (Object) this;
        if (!(menu.getTarget() instanceof IActionHost actionHost)) {
            return null;
        }
        IGridNode node = actionHost.getActionableNode();
        return node == null ? null : node.getGrid();
    }

    @Unique
    private void appliedenhancements$releaseInventoryReservation() {
        if (appliedenhancements$inventoryReservation != null) {
            appliedenhancements$inventoryReservation.close();
            appliedenhancements$inventoryReservation = null;
        }
        appliedenhancements$reservedPlan = null;
    }

    @Unique
    private void appliedenhancements$sendCalculationProgress(
            ServerPlayer player, CraftConfirmMenu menu) {
        var progress = appliedenhancements$progressBinding.currentProgress();
        if (progress == null) return;
        var snapshot = progress.snapshot(++appliedenhancements$progressRevision);
        if (snapshot.phase() == CraftingCalculationProgressPhase.IDLE
                || snapshot.phase() == appliedenhancements$terminalPhaseSent) return;
        if (!Config.ENABLE_PROGRESS_DISPLAY.get()) {
            if (!snapshot.phase().terminal()) return;
            snapshot = new CraftingCalculationProgressSnapshot(snapshot.generation(), snapshot.revision(),
                    snapshot.phase(), snapshot.path(), 0, 0, 0, -1, 0, 0, false);
        }
        appliedenhancements$lastProgressSyncTick = player.serverLevel().getGameTime();
        PacketDistributor.sendToPlayer(
                player,
                new CraftingCalculationProgressPayload(menu.containerId, snapshot));
        if (snapshot.phase().terminal()) {
            appliedenhancements$terminalPhaseSent = snapshot.phase();
        }
    }

    @Inject(method = "removed", at = @At("HEAD"))
    private void appliedenhancements$cancelProgressWhenClosed(
            net.minecraft.world.entity.player.Player player,
            CallbackInfo callback) {
        if (!((CraftConfirmMenu) (Object) this).isClientSide()) {
            appliedenhancements$releaseInventoryReservation();
            appliedenhancements$cancelProgress();
        }
    }
}
