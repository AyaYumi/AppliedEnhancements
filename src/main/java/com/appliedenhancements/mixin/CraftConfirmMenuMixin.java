package com.appliedenhancements.mixin;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.crafting.ICraftingService;
import appeng.api.networking.crafting.ICraftingSimulationRequester;
import appeng.api.networking.crafting.ICraftingSubmitResult;
import appeng.api.networking.security.IActionHost;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.crafting.CraftingPlan;
import appeng.me.helpers.PlayerSource;
import appeng.menu.MenuOpener;
import appeng.menu.me.crafting.CraftAmountMenu;
import appeng.menu.me.crafting.CraftConfirmMenu;
import com.appliedenhancements.ae2.LongCraftingAmountMenuBridge;
import com.appliedenhancements.ae2.LongCraftingConfirmMenuBridge;
import com.appliedenhancements.Config;
import com.github.appliedenhancements.integration.ae2.CraftingCalculationProgressPhase;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.appliedenhancements.network.AelisCyclePreviewPayload;
import com.appliedenhancements.network.AelisPlanGraphPayload;
import com.appliedenhancements.network.AelisPlanGraphRequest;
import com.appliedenhancements.plan.AelisCyclePreview;
import com.appliedenhancements.plan.AelisPlanGraph;
import com.appliedenhancements.runtime.AelisCyclePreviewBuilder;
import com.appliedenhancements.runtime.AelisPlanGraphBuilder;
import com.appliedenhancements.ae2.GridPlanningMenu;
import com.appliedenhancements.runtime.CraftingSubmissionScope;
import com.appliedenhancements.runtime.CraftingProgressSnapshotOrder;
import com.appliedenhancements.runtime.CraftingProgressTaskBinding;
import com.appliedenhancements.runtime.DataEnergisticsMenuCompat;
import com.appliedenhancements.runtime.ManualCraftingInventoryLock;
import com.github.appliedenhancements.integration.ae2.CraftingCalculationProgressHandle;
import com.github.appliedenhancements.integration.ae2.CraftingCalculationProgressMenuBridge;
import com.github.appliedenhancements.integration.ae2.CraftingCalculationProgressSnapshot;
import com.github.appliedenhancements.integration.ae2.AelisCalculationPath;
import com.github.appliedenhancements.integration.ae2.AelisCalculationPathCarrier;
import com.github.appliedenhancements.integration.ae2.AelisBigIntegerCraftAmountsCarrier;
import com.github.appliedenhancements.integration.ae2.AelisCalculationPathMenuBridge;
import com.github.appliedenhancements.integration.ae2.AelisCyclicCraftAmountsCarrier;
import com.github.appliedenhancements.network.CraftingCalculationPathPayload;
import com.github.appliedenhancements.network.CraftingCalculationProgressPayload;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import com.appliedenhancements.network.NetworkHandler;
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

@Mixin(value = CraftConfirmMenu.class, remap = false)
public abstract class CraftConfirmMenuMixin implements CraftingCalculationProgressMenuBridge,
        LongCraftingConfirmMenuBridge, AelisCalculationPathMenuBridge, com.appliedenhancements.ae2.ExactCraftingMenuBridge,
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
        NetworkHandler.sendToServer(new AelisPlanGraphRequest(menu.containerId, appliedenhancements$graphRequest));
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
            data = packet.encodeForTransfer();
        } catch (RuntimeException | LinkageError unavailable) {
            appliedenhancements$cachedGraph = new AelisPlanGraph(java.util.List.of(), java.util.List.of(), -1, false);
            packet = new AelisPlanGraphPayload(menu.containerId, request, appliedenhancements$cachedGraph);
            data = null;
            com.appliedenhancements.runtime.AelisPlanningLog.warning("plan_graph",
                    "Could not read the optional crafting dependency graph; original plan retained", unavailable);
        }
        try {
            if (appliedenhancements$cachedCyclePreview == null) {
                appliedenhancements$cachedCyclePreview = AelisCyclePreviewBuilder.build(this.result);
            }
            if (!appliedenhancements$cachedCyclePreview.isEmpty()) {
                NetworkHandler.sendToPlayer(player, new AelisCyclePreviewPayload(
                        menu.containerId, request, appliedenhancements$cachedCyclePreview));
            }
        } catch (RuntimeException | LinkageError unavailable) {
            com.appliedenhancements.runtime.AelisPlanningLog.warning("cycle_preview",
                    "Could not build or send optional cycle preview; dependency graph retained", unavailable);
        }
        if (data != null) {
            if (data.length > AelisPlanGraphPayload.MAX_DIRECT_BYTES) {
                appliedenhancements$graphData = data;
                return;
            }
        }
        NetworkHandler.sendToPlayer(player, packet);
    }

    @Inject(method = { "broadcastChanges", "m_38946_" }, at = @At("RETURN"))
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
        NetworkHandler.sendToPlayer(player, new AelisPlanGraphPayload.Part(menu.containerId,
                appliedenhancements$graphSendRequest, data.length, offset, java.util.Arrays.copyOfRange(data, offset, end)));
        appliedenhancements$graphOffset = end;
        if (end == data.length) appliedenhancements$graphData = null;
    }

    @Inject(method = { "removed", "m_6877_" }, at = @At("HEAD"))
    private void appliedenhancements$discardGraphTransfer(net.minecraft.world.entity.player.Player player,
            CallbackInfo callback) {
        appliedenhancements$graphData = null;
        appliedenhancements$graphAssembly = null;
        appliedenhancements$cachedGraph = null;
        appliedenhancements$cachedCyclePreview = null;
        appliedenhancements$graphSource = null;
    }
    @Unique private ICraftingPlan appliedenhancements$forcedRetryPlan;
    @Unique private BigInteger appliedenhancements$exactRequestedAmount;

    @Override public boolean appliedenhancements$planExact(AEKey what, BigInteger requested) {
        var request = new com.appliedenhancements.api.AelisExactRequest(requested);
        if (!Config.MAX_CRAFTING_ORDER_AMOUNT.get().supportsBigInteger()) return false;
        return appliedenhancements$planRequested(what, request.projection(), CalculationStrategy.REPORT_MISSING_ITEMS, requested);
    }
    @Unique
    private static final AtomicLong appliedenhancements$nextProgressGeneration = new AtomicLong();

    /** How long a confirm menu may stay open without any planning job before it is closed. */
    @Unique
    private static final int APPLIEDENHANCEMENTS_STALLED_PLAN_TICKS = 100;

    @Shadow
    private ICraftingPlan result;

    @Shadow private int amount;

    @Shadow
    private AEKey whatToCraft;

    @Shadow
    private Future<ICraftingPlan> job;

    @Shadow
    private appeng.menu.me.crafting.CraftingPlanSummary plan;

    @Unique
    private final CraftingProgressTaskBinding appliedenhancements$progressBinding =
            new CraftingProgressTaskBinding();

    @Unique
    private CraftingCalculationProgressSnapshot appliedenhancements$calculationProgress =
            CraftingCalculationProgressSnapshot.idle();

    @Unique
    private long appliedenhancements$progressRevision;

    @Unique
    private long appliedenhancements$lastProgressSyncTick = Long.MIN_VALUE;

    @Unique
    private CraftingCalculationProgressPhase appliedenhancements$terminalPhaseSent;
    @Unique private boolean appliedenhancements$hasPlanned;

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
    private long appliedenhancements$requestedAmount;

    @Unique
    private CalculationStrategy appliedenhancements$calculationStrategy =
            CalculationStrategy.REPORT_MISSING_ITEMS;

    @Unique
    private ManualCraftingInventoryLock.Reservation appliedenhancements$inventoryReservation;

    @Unique
    private ICraftingPlan appliedenhancements$reservedPlan;

    @Unique
    private int appliedenhancements$reservationConflictReplans;

    @Unique
    private boolean appliedenhancements$replanningAfterReservationConflict;

    /** Server ticks this menu spent without a planning job and without a plan. */
    @Unique
    private int appliedenhancements$idleTicksWithoutPlanning;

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
            NetworkHandler.sendToPlayer(player, new CraftingCalculationProgressPayload(menu.containerId, started));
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
        appliedenhancements$cyclePreview = null;
        appliedenhancements$graphBinding = null;
        appliedenhancements$graphSource = null;
        appliedenhancements$cachedGraph = null;
        appliedenhancements$cachedCyclePreview = null;
        appliedenhancements$graphData = null;
        appliedenhancements$graphAssembly = null;
        appliedenhancements$forcedRetryPlan = null;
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
    private void appliedenhancements$beforeNativePlan(AEKey key, int amount, CalculationStrategy strategy,
            CallbackInfoReturnable<Boolean> callback) {
        var menu = (CraftConfirmMenu) (Object) this;
        if (!menu.isClientSide() && (GridPlanningMenu.enabled(menu) || appliedenhancements$hasPlanned)) {
            appliedenhancements$clearDisplayedPlan();
            if (!appliedenhancements$replanningAfterReservationConflict) {
                appliedenhancements$reservationConflictReplans = 0;
            }
            appliedenhancements$requestedAmount = amount;
            appliedenhancements$exactRequestedAmount = null;
            appliedenhancements$calculationStrategy = strategy;
            appliedenhancements$releaseInventoryReservation();
            appliedenhancements$cancelProgress();
        }
    }

    @Override
    public boolean appliedenhancements$planLong(
            AEKey what, long requestedAmount, CalculationStrategy strategy) {
        return appliedenhancements$planRequested(what, requestedAmount, strategy, null);
    }

    @Unique private boolean appliedenhancements$planRequested(AEKey what, long requestedAmount,
            CalculationStrategy strategy, BigInteger exact) {
        var menu = (CraftConfirmMenu) (Object) this;
        if (menu.isClientSide() || !GridPlanningMenu.enabled(menu) || what == null || requestedAmount <= 0 || strategy == null
                || !Config.MAX_CRAFTING_ORDER_AMOUNT.get().isEnabled()) {
            return false;
        }
        if (!appliedenhancements$replanningAfterReservationConflict) {
            appliedenhancements$reservationConflictReplans = 0;
        }
        appliedenhancements$cancelProgress();
        appliedenhancements$releaseInventoryReservation();
        appliedenhancements$calculationStrategy = strategy;
        if (this.job != null) {
            this.job.cancel(true);
        }

        var target = menu.getTarget();
        if (!(target instanceof IActionHost actionHost)) {
            return false;
        }
        IGridNode gridNode = actionHost.getActionableNode();
        if (gridNode == null) {
            return false;
        }
        IGrid grid = gridNode.getGrid();

        this.result = null;
        appliedenhancements$clearDisplayedPlan();
        menu.clearError();
        this.whatToCraft = what;
        this.amount = (int) Math.min(Integer.MAX_VALUE, requestedAmount);
        this.appliedenhancements$requestedAmount = requestedAmount;
        this.appliedenhancements$exactRequestedAmount = exact;

        ICraftingSimulationRequester requester = new ICraftingSimulationRequester() {
            @Override
            public IActionSource getActionSource() {
                return new PlayerSource(menu.getPlayer(), actionHost);
            }

            @Override
            public IGridNode getGridNode() {
                return gridNode;
            }
        };

        var progress = appliedenhancements$beginTask(null);
        progress.requested(what, exact != null ? exact : BigInteger.valueOf(requestedAmount));
        try (var scope = CraftingSubmissionScope.withProgress(progress)) {
            Future<ICraftingPlan> rawJob = exact != null
                    ? com.appliedenhancements.api.AelisExactCraftingService.begin(menu.getLevel(), requester,
                            new com.appliedenhancements.api.AelisCraftingRequest(what, exact, strategy))
                    : grid.getCraftingService().beginCraftingCalculation(
                    menu.getLevel(),
                    requester,
                    what,
                    requestedAmount,
                    strategy);
            this.job = rawJob;
            progress.bind(rawJob);
            return true;
        } catch (RuntimeException | Error failure) {
            appliedenhancements$submissionFailed(progress, failure);
            throw failure;
        }
    }

    @Inject(method = "replan", at = @At("HEAD"), cancellable = true)
    private void appliedenhancements$replanLong(CallbackInfo callback) {
        var menu = (CraftConfirmMenu) (Object) this;
        if (menu.isClientSide()) {
            if (GridPlanningMenu.enabled(menu)) appliedenhancements$clearDisplayedPlan();
            return;
        }
        if (!appliedenhancements$replanningAfterReservationConflict) {
            appliedenhancements$reservationConflictReplans = 0;
        }
        if (appliedenhancements$requestedAmount > Integer.MAX_VALUE && !GridPlanningMenu.enabled(menu)) {
            menu.clearError();
            menu.getPlayer().displayClientMessage(Component.translatable("appliedenhancements.error.aelis.replan_disabled"), true);
            callback.cancel();
            return;
        }
        if (appliedenhancements$exactRequestedAmount != null && whatToCraft != null) {
            if (!appliedenhancements$planRequested(whatToCraft,
                    new com.appliedenhancements.api.AelisExactRequest(appliedenhancements$exactRequestedAmount).projection(),
                    CalculationStrategy.CRAFT_LESS, appliedenhancements$exactRequestedAmount)) menu.goBack();
            callback.cancel(); return;
        }
        if (appliedenhancements$requestedAmount <= Integer.MAX_VALUE || this.whatToCraft == null) {
            return;
        }
        if (!appliedenhancements$planLong(
                this.whatToCraft,
                appliedenhancements$requestedAmount,
                CalculationStrategy.CRAFT_LESS)) {
            menu.goBack();
        }
        callback.cancel();
    }

    @Inject(method = "goBack", at = @At("HEAD"), cancellable = true)
    private void appliedenhancements$returnToLongAmountScreen(CallbackInfo callback) {
        var menu = (CraftConfirmMenu) (Object) this;
        if (!menu.isClientSide()) {
            appliedenhancements$releaseInventoryReservation();
        }
        if (!GridPlanningMenu.enabled(menu) && appliedenhancements$requestedAmount <= Integer.MAX_VALUE) return;
        long requestedAmount = appliedenhancements$effectiveRequestedAmount(menu);
        if (!(menu.getPlayer() instanceof ServerPlayer player)
                || requestedAmount <= Integer.MAX_VALUE
                || this.whatToCraft == null
                || menu.getLocator() == null) {
            return;
        }

        if (!GridPlanningMenu.enabled(menu)) {
            menu.getHost().returnToMainMenu(player, menu);
            callback.cancel();
            return;
        }
        menu.clearError();
        MenuOpener.open(CraftAmountMenu.TYPE, player, menu.getLocator());
        if (player.containerMenu instanceof CraftAmountMenu amountMenu
                && amountMenu instanceof LongCraftingAmountMenuBridge bridge) {
            bridge.appliedenhancements$setWhatToCraftLong(
                    this.whatToCraft, requestedAmount);
            DataEnergisticsMenuCompat.restoreAmountScreen(
                    menu, amountMenu, requestedAmount);
            amountMenu.broadcastChanges();
            NetworkHandler.sendToPlayer(player, new com.appliedenhancements.network.ExactCraftingAmountSyncPayload(
                    amountMenu.containerId, appliedenhancements$exactRequestedAmount != null
                            ? appliedenhancements$exactRequestedAmount.toString() : Long.toString(requestedAmount)));
        }
        callback.cancel();
    }

    @Unique
    private long appliedenhancements$effectiveRequestedAmount(CraftConfirmMenu menu) {
        if (appliedenhancements$requestedAmount > 0) {
            return appliedenhancements$requestedAmount;
        }
        return DataEnergisticsMenuCompat.requestedAmount(menu)
                .orElse(Math.max(0L, this.amount));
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
        if (!GridPlanningMenu.enabled(this)) return original.call(craftingService, level, requester, what, amount, strategy);
        appliedenhancements$requestedAmount = amount;
        appliedenhancements$calculationStrategy = strategy;
        var progress = appliedenhancements$beginTask(null);
        progress.requested(what, BigInteger.valueOf(amount));
        try (var scope = CraftingSubmissionScope.withProgress(progress)) {
            Future<ICraftingPlan> rawJob = original.call(
                    craftingService,
                    level,
                    requester,
                    what,
                    amount,
                    strategy);
            progress.bind(rawJob);
            return rawJob;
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
        if (!GridPlanningMenu.enabled(this)) return submit.getAsBoolean();
        appliedenhancements$exactRequestedAmount = count.bitLength() > 63 ? count : null;
        appliedenhancements$requestedAmount = count.min(BigInteger.valueOf(Long.MAX_VALUE)).longValue();
        appliedenhancements$releaseInventoryReservation();
        appliedenhancements$clearDisplayedPlan();
        var progress = appliedenhancements$beginTask(null);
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
        var received = CraftingSubmissionScope.claim(incoming);
        if (received == null && !GridPlanningMenu.enabled(this)) {
            if (current != null) {
                appliedenhancements$cancelProgress();
                appliedenhancements$releaseInventoryReservation();
                appliedenhancements$clearDisplayedPlan();
            }
            return;
        }
        appliedenhancements$releaseInventoryReservation();
        appliedenhancements$clearDisplayedPlan();
        this.result = null;
        var progress = appliedenhancements$beginTask(received);
        if (received == null) progress.requested(whatToCraft, BigInteger.valueOf(appliedenhancements$effectiveRequestedAmount((CraftConfirmMenu) (Object) this)));
        progress.bind(incoming);
    }

    @org.spongepowered.asm.mixin.injection.ModifyArg(method = {"broadcastChanges", "m_38946_"}, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/player/Player;sendSystemMessage(Lnet/minecraft/network/chat/Component;)V", remap = true))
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

    @Unique
    private AelisCalculationPath appliedenhancements$resolveCalculationPath(ICraftingPlan plan) {
        AelisCalculationPath carriedPath = plan instanceof AelisCalculationPathCarrier carrier
                ? carrier.molecularmanipulator$getCalculationPath()
                : null;
        if (carriedPath != null && (carriedPath != AelisCalculationPath.AE2_NATIVE || plan instanceof CraftingPlan)) {
            return carriedPath;
        }
        if (plan != null && !(plan instanceof CraftingPlan)) {
            return AelisCalculationPath.EXTERNAL;
        }
        return appliedenhancements$calculationPath;
    }

    @Inject(method = { "broadcastChanges", "m_38946_" }, at = @At(value = "INVOKE",
            target = "Lappeng/menu/me/crafting/CraftConfirmMenu;sendPacketToClient(Lappeng/core/sync/BasePacket;)V"))
    private void appliedenhancements$syncCalculationPath(CallbackInfo callback) {
        var menu = (CraftConfirmMenu) (Object) this;
        if (menu.isClientSide()
                || this.result == null
                || !(menu.getPlayer() instanceof ServerPlayer player)) {
            return;
        }

        // The first progress snapshot of a generation clears the previous plan on the client.
        // Publish it before the replacement plan's metadata and AE2 summary.
        var path = appliedenhancements$resolveCalculationPath(this.result);
        var progress = appliedenhancements$progressBinding.currentProgress();
        if (!path.isAelisAttempt() && progress == null && !appliedenhancements$hasPlanned) return;
        // A native replacement must clear any previous AELIS metadata on the client once.
        appliedenhancements$hasPlanned = progress != null || path.isAelisAttempt();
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
        NetworkHandler.sendToPlayer(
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

    @Inject(method = { "broadcastChanges", "m_38946_" }, at = @At("RETURN"))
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

    @Inject(method = { "broadcastChanges", "m_38946_" }, at = @At("RETURN"))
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

    @Override
    public void appliedenhancements$startForced() {
        var menu = (CraftConfirmMenu) (Object) this;
        if (menu.isClientSide()) {
            NetworkHandler.sendToServer(new com.appliedenhancements.network.ForceCraftingStartPayload(menu.containerId));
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
        appliedenhancements$forcedRetryPlan = original;
        this.result = forced;
        if (appliedenhancements$reservedPlan == original) appliedenhancements$reservedPlan = forced;
        try {
            menu.startJob();
        } finally {
            if (this.result == forced) this.result = original;
            if (appliedenhancements$reservedPlan == forced) appliedenhancements$reservedPlan = original;
        }
    }

    @WrapMethod(method = "startJob")
    private void appliedenhancements$ownReservationThroughoutStart(Operation<Void> original) {
        if (this.result != null && this.result == appliedenhancements$forcedRetryPlan && this.result.simulation()) {
            appliedenhancements$startForced();
            return;
        }
        if (!ManualCraftingInventoryLock.enabled()) {
            appliedenhancements$releaseInventoryReservation();
        }
        var reservation = this.result == appliedenhancements$reservedPlan
                ? appliedenhancements$inventoryReservation
                : null;
        try {
            if (reservation == null) original.call();
            else reservation.submit(() -> original.call());
        } catch (RuntimeException | Error failure) {
            appliedenhancements$releaseInventoryReservation();
            throw failure;
        }
    }

    @WrapOperation(method = "startJob", at = @At(value = "INVOKE",
            target = "Lappeng/api/networking/crafting/ICraftingSubmitResult;successful()Z"))
    private boolean appliedenhancements$releaseSuccessfulReservation(ICraftingSubmitResult result, Operation<Boolean> original) {
        boolean successful = original.call(result);
        if (successful) {
            appliedenhancements$forcedRetryPlan = null;
            appliedenhancements$releaseInventoryReservation();
        }
        return successful;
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
        boolean replanned;
        appliedenhancements$replanningAfterReservationConflict = true;
        try {
            replanned = this.whatToCraft != null
                    && (appliedenhancements$exactRequestedAmount != null
                            ? appliedenhancements$planExact(this.whatToCraft, appliedenhancements$exactRequestedAmount)
                            : appliedenhancements$requestedAmount > Integer.MAX_VALUE
                            ? appliedenhancements$planLong(
                                    this.whatToCraft,
                                    appliedenhancements$requestedAmount,
                                    appliedenhancements$calculationStrategy)
                            : menu.planJob(this.whatToCraft,
                                    Math.toIntExact(appliedenhancements$requestedAmount),
                                    appliedenhancements$calculationStrategy));
        } finally {
            appliedenhancements$replanningAfterReservationConflict = false;
        }
        if (!replanned) {
            menu.goBack();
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
        NetworkHandler.sendToPlayer(
                player,
                new CraftingCalculationProgressPayload(menu.containerId, snapshot));
        if (snapshot.phase().terminal()) {
            appliedenhancements$terminalPhaseSent = snapshot.phase();
        }
    }

    /**
     * AE2 leaves the plan screen open forever when a confirmation menu never
     * receives a planning job, for example when another mod mixes into the plan
     * bookkeeping and fails. Close such a screen instead of showing an endless
     * "calculating" dialog.
     */
    @Inject(method = { "broadcastChanges", "m_38946_" }, at = @At("RETURN"))
    private void appliedenhancements$closeStalledPlanScreen(CallbackInfo callback) {
        var menu = (CraftConfirmMenu) (Object) this;
        if (menu.isClientSide()
                || !(menu.getPlayer() instanceof ServerPlayer player)
                || player.containerMenu != menu) {
            return;
        }
        if (this.job != null || this.result != null || menu.getPlan() != null) {
            appliedenhancements$idleTicksWithoutPlanning = 0;
            return;
        }
        if (!GridPlanningMenu.enabled(menu)) return;
        if (++appliedenhancements$idleTicksWithoutPlanning
                < APPLIEDENHANCEMENTS_STALLED_PLAN_TICKS) {
            return;
        }
        appliedenhancements$idleTicksWithoutPlanning = 0;
        player.sendSystemMessage(Component.translatable(
                "message.appliedenhancements.crafting_plan_stalled"));
        menu.goBack();
        if (player.containerMenu == menu) {
            player.closeContainer();
        }
    }

    @Inject(method = { "removed", "m_6877_" }, at = @At("HEAD"))
    private void appliedenhancements$cancelProgressWhenClosed(
            net.minecraft.world.entity.player.Player player,
            CallbackInfo callback) {
        if (!((CraftConfirmMenu) (Object) this).isClientSide()) {
            appliedenhancements$releaseInventoryReservation();
            appliedenhancements$cancelProgress();
        }
    }
}
