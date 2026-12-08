package com.appliedenhancements.runtime;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.crafting.ICraftingRequester;
import appeng.api.networking.crafting.ICraftingSubmitResult;
import appeng.api.networking.security.IActionSource;
import appeng.crafting.execution.CraftingSubmitResult;
import appeng.me.InWorldGridNode;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import appeng.me.service.CraftingService;
import com.appliedenhancements.api.AelisExactCraftingPlanApi;
import com.appliedenhancements.api.AelisCpuExecutionApi;
import com.google.common.collect.ImmutableSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

/** A standard emit-only job reserves the selected physical CPU; only the worker sees the real recipes or inputs. */
public final class AelisGridOrders {
    private record Active(ICraftingCPU host, AelisCpuLease lease, CraftingCPUCluster worker) {}
    private final IGrid grid;
    private final CraftingService service;
    // Requester notifications can synchronously submit another job during cancellation.
    private final List<Active> active = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final IdentityHashMap<ICraftingCPU, CraftingCPUCluster> replacements = new IdentityHashMap<>();
    private final Map<UUID,AelisCpuLease> recovery = new HashMap<>();
    private boolean inspecting;
    private AelisOrderStore store;

    public AelisGridOrders(IGrid grid, CraftingService service) { this(grid, service, null); }

    AelisGridOrders(IGrid grid, CraftingService service, @Nullable AelisOrderStore store) {
        this.grid = grid; this.service = service; this.store = store;
    }

    public @Nullable ICraftingSubmitResult submit(ICraftingPlan plan, ICraftingRequester requester, ICraftingCPU target,
            IActionSource source, BiFunction<ICraftingPlan,ICraftingRequester,ICraftingSubmitResult> submitHost) {
        if (target instanceof CraftingCPUCluster c && AelisManagedCpu.managed(c)) return CraftingSubmitResult.CPU_BUSY;
        if (plan.simulation() || !AelisJobBatchDispatch.planned(plan) || plan.patternTimes().isEmpty()) return null;
        // Do not downcast arbitrary exact quantities into a second, long-sized task ledger.
        if (target != null && integrated(target)
                || AelisExactCraftingPlanApi.executionRequirement(plan).requiresExactExecution()) return null;
        var pivot = grid.getPivot();
        if (pivot == null || pivot.getLevel() == null) return CraftingSubmitResult.CPU_OFFLINE;
        GlobalPos anchor = position(pivot);
        if (anchor == null) {
            for (var node : grid.getNodes()) {
                anchor = position(node);
                if (anchor != null) break;
            }
        }
        if (anchor == null) return CraftingSubmitResult.CPU_OFFLINE;
        var ledger = store(pivot.getLevel());
        var lease = new AelisCpuLease(UUID.randomUUID(), grid);
        var reservation = submitHost.apply(lease.plan(plan.bytes()), lease);
        if (!reservation.successful()) return reservation;
        var link = reservation.link();
        if (link == null) throw new IllegalStateException("CPU accepted requester job without returning its link");
        lease.attach(link);
        boolean retain = false;
        try {
            ICraftingCPU host = null;
            for (var cpu : physical()) {
                if (lease.ticket.equals(AelisCpuLease.ticketOf(cpu))) {
                    host = cpu;
                    break;
                }
            }
            if (host == null) return CraftingSubmitResult.CPU_OFFLINE;
            var worker = AelisManagedCpu.create(grid, host, ledger::setDirty);
            var record = new Active(host, lease, worker);
            bind(record, anchor);
            try {
                return worker.submitJob(grid, plan, source, requester);
            } finally {
                retain = worker.craftingLogic.hasJob() || !worker.craftingLogic.getInventory().list.isEmpty();
                if (!retain) forget(record);
            }
        } finally {
            if (!retain) lease.release();
        }
    }

    private static boolean integrated(ICraftingCPU cpu) {
        return AelisCpuExecutionApi.ownsExecution(cpu)
                || cpu instanceof CraftingCPUCluster c
                        && (AelisJobBatchDispatch.externallyOwned(c.craftingLogic)
                                || c.craftingLogic.getClass() == appeng.crafting.execution.CraftingCpuLogic.class);
    }

    private AelisOrderStore store(ServerLevel level) {
        if (store == null) store = AelisOrderStore.get(level);
        return store;
    }

    private ImmutableSet<ICraftingCPU> physical() {
        inspecting = true;
        try { return service.getCpus(); } finally { inspecting = false; }
    }

    public ImmutableSet<ICraftingCPU> visible(ImmutableSet<ICraftingCPU> cpus) {
        if (active.isEmpty() && !inspecting) return cpus;
        var visible = ImmutableSet.<ICraftingCPU>builder();
        for (var cpu : cpus) {
            if (cpu instanceof CraftingCPUCluster c && AelisManagedCpu.managed(c)) continue;
            var worker = inspecting ? null : replacements.get(cpu);
            visible.add(worker == null ? cpu : worker);
        }
        return visible.build();
    }

    public boolean contains(ICraftingCPU cpu) { return replacements.containsValue(cpu); }

    private void bind(Active record, GlobalPos anchor) {
        store.track(record.lease.ticket, record.worker, record.lease.save(), anchor);
        active.add(record);
        replacements.put(record.host, record.worker);
    }
    private void forget(Active record) {
        active.remove(record); replacements.remove(record.host, record.worker); store.forget(record.lease.ticket);
    }

    private static @Nullable GlobalPos position(IGridNode node) {
        var pos = node instanceof InWorldGridNode world ? world.getLocation()
                : node.getOwner() instanceof BlockEntity be ? be.getBlockPos() : null;
        var level = node.getLevel();
        return pos == null || level == null ? null : GlobalPos.of(level.dimension(), pos);
    }

    /** Called after the physical cluster set is refreshed and before AE2 iterates links or ticks CPUs. */
    public void reconcile(Set<CraftingCPUCluster> clusters) {
        var pivot = grid.getPivot();
        if (pivot == null || pivot.getLevel() == null) {
            detach(clusters);
            return;
        }
        var level = pivot.getLevel();
        var ledger = store(level);
        if (active.isEmpty() && recovery.isEmpty() && !ledger.hasColdOrders()) return;
        var cpus = physical();
        for (var a : active) {
            boolean present = cpus.contains(a.host);
            boolean owns = present && a.lease.ticket.equals(AelisCpuLease.ticketOf(a.host));
            if (!present && !a.lease.ended()) {
                checkpoint(a, clusters);
                replacements.remove(a.host, a.worker); active.remove(a); continue;
            }
            if (!owns || a.lease.ended()) a.worker.cancelJob();
            if (!a.worker.isBusy() && a.worker.craftingLogic.getInventory().list.isEmpty()) {
                a.lease.release(); clusters.remove(a.worker); ledger.forget(a.lease.ticket);
                replacements.remove(a.host, a.worker); active.remove(a);
            } else clusters.add(a.worker);
        }
        recovery.values().removeIf(lease -> {
            if (ledger.contains(lease.ticket)) return false;
            lease.release();
            return true;
        });
        if (!ledger.hasColdOrders()) { recovery.clear(); return; }
        pivot = grid.getPivot();
        if (pivot == null || pivot.getLevel() == null) {
            detach(clusters);
            return;
        }
        level = pivot.getLevel();
        for (var host : cpus) {
            var ticket = AelisCpuLease.ticketOf(host);
            if (ticket != null && ledger.contains(ticket) && !ledger.bound(ticket)) {
                var lease = new AelisCpuLease(ticket,grid);
                lease.restore(ledger.lease(ticket),service);
                restore(lease,host,clusters,false,level);
            }
        }
        // A removed/canceled physical CPU might never advertise the ticket again. Reconnect its
        // requester at the saved anchor; AE2's nexus determines cancellation after its normal grace period.
        if (ledger.hasColdOrders() && level.getGameTime() % 40 == 0) {
            for (var node : grid.getNodes()) {
                var pos = position(node);
                if (pos == null) continue;
                for (var id : ledger.ticketsAt(pos)) recovery.computeIfAbsent(id, key -> {
                    var lease = new AelisCpuLease(key,grid); lease.restore(ledger.lease(key),service); return lease;
                });
            }
        }
        var recoveryLevel = level;
        recovery.values().removeIf(lease -> {
            if (!ledger.contains(lease.ticket) || ledger.bound(lease.ticket)) return true;
            if (!lease.ended()) return false;
            // Accounting-only binding: never run another recipe when the lease no longer exists.
            restore(lease,new CraftingCPUCluster(BlockPos.ZERO,BlockPos.ZERO),clusters,true,recoveryLevel); return true;
        });
    }
    private void restore(AelisCpuLease lease, ICraftingCPU host, Set<CraftingCPUCluster> clusters, boolean cancel,
            ServerLevel level) {
        var state = store.checkpoint(lease.ticket);
        if (state == null || grid.getPivot() == null) return;
        var worker = AelisManagedCpu.create(grid,host,store::setDirty);
        worker.readFromNBT(state,level.registryAccess());
        bind(new Active(host,lease,worker),store.anchor(lease.ticket));
        if (cancel || lease.ended()) worker.cancelJob();
        clusters.add(worker);
    }
    private void checkpoint(Active order, Set<CraftingCPUCluster> clusters) {
        if (store != null) store.detach(order.lease.ticket, order.lease.save());
        // Keep the original requester while this grid lives so recovery or an operator refund can release it.
        recovery.put(order.lease.ticket, order.lease);
        if (order.worker.craftingLogic.getLastLink() instanceof appeng.crafting.CraftingLink link) link.setNexus(null);
        clusters.remove(order.worker);
    }
    public void detach(Set<CraftingCPUCluster> clusters) {
        for (var a : active) {
            checkpoint(a, clusters);
        }
        active.clear(); replacements.clear(); recovery.clear();
    }
}
