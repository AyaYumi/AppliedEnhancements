package com.appliedenhancements.runtime;

import java.util.Objects;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.security.IActionHost;
import appeng.api.networking.security.IActionSource;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

/** Supplies the environment of a native CPU whose job and inventory belong to a grid order. */
public final class AelisManagedCpu {
    public interface Access {
        AelisManagedCpu appliedenhancements$managedBinding();
        void appliedenhancements$bindManagedCpu(AelisManagedCpu binding);
    }

    private static final IActionSource NO_MACHINE = IActionSource.empty();

    private final IGrid grid;
    private final ICraftingCPU host;
    private final Runnable dirty;
    private Level lastLevel;
    private IGridNode sourceNode;
    private IActionSource source = NO_MACHINE;

    AelisManagedCpu(IGrid grid, ICraftingCPU host, Runnable dirty) {
        this.grid = Objects.requireNonNull(grid);
        this.host = Objects.requireNonNull(host);
        this.dirty = Objects.requireNonNull(dirty);
        lastLevel = Objects.requireNonNull(node(), "Cannot bind a crafting CPU to an empty grid").getLevel();
    }

    public static CraftingCPUCluster create(IGrid grid, ICraftingCPU host, Runnable dirty) {
        var binding = new AelisManagedCpu(grid, host, dirty);
        // Never attach real blocks/monitors or expose the host's CPU logic to the managed job.
        var cluster = new CraftingCPUCluster(BlockPos.ZERO, BlockPos.ZERO);
        ((Access) (Object) cluster).appliedenhancements$bindManagedCpu(binding);
        return cluster;
    }

    public static boolean managed(CraftingCPUCluster cluster) {
        return (Object) cluster instanceof Access access && access.appliedenhancements$managedBinding() != null;
    }

    public ICraftingCPU host() {
        return host;
    }

    public IGridNode node() {
        return grid.getPivot();
    }

    public Level level() {
        var pivot = node();
        if (pivot != null) {
            lastLevel = pivot.getLevel();
        }
        // Even after the last node is removed, native cancellation can still notify the job owner.
        return lastLevel;
    }

    public IActionSource source() {
        var pivot = node();
        if (pivot != sourceNode) {
            sourceNode = pivot;
            source = pivot != null && pivot.getOwner() instanceof IActionHost machine
                    ? IActionSource.ofMachine(machine) : NO_MACHINE;
        }
        return source;
    }

    public void markDirty() {
        dirty.run();
    }
}
