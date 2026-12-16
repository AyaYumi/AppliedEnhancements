package com.github.appliedenhancements.integration.ae2;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.crafting.ICraftingService;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.CraftBranchFailure;
import appeng.crafting.CraftingCalculation;
import appeng.crafting.CraftingTreeNode;
import appeng.crafting.CraftingTreeProcess;
import appeng.crafting.execution.InputTemplate;
import appeng.crafting.inv.CraftingSimulationState;
import appeng.crafting.inv.ICraftingInventory;
import net.minecraft.world.level.Level;

import java.util.ArrayList;

public interface AelisCraftingTreeNodeBridge {
    CraftingCalculation molecularmanipulator$getJob();

    /** Recreate one pruned process with this occurrence as its real AE2 parent. */
    default CraftingTreeProcess molecularmanipulator$restoreProcess(ICraftingService service, IPatternDetails pattern) {
        return new CraftingTreeProcess(service, molecularmanipulator$getJob(), pattern, (CraftingTreeNode) this);
    }

    AEKey molecularmanipulator$getWhat();

    long molecularmanipulator$getAmount();

    IPatternDetails.IInput molecularmanipulator$getParentInput();

    Level molecularmanipulator$getLevel();

    boolean molecularmanipulator$canEmit();

    ArrayList<CraftingTreeProcess> molecularmanipulator$getProcesses();

    default void aelis$setProcesses(ArrayList<CraftingTreeProcess> processes) {
    }

    void molecularmanipulator$buildChildPatterns();

    Iterable<InputTemplate> molecularmanipulator$getValidItemTemplates(ICraftingInventory inventory);

    default void molecularmanipulator$request(CraftingSimulationState inventory, long requestedAmount,
            KeyCounter containerItems) throws CraftBranchFailure, InterruptedException {
        com.github.appliedenhancements.crafting.aelis.AelisCompatibilityExecutor.request(
                (CraftingTreeNode) this, inventory, requestedAmount, containerItems);
    }

    default void aelis$nativeRequest(CraftingSimulationState inventory, long requestedAmount,
            KeyCounter containerItems) throws CraftBranchFailure, InterruptedException {
        molecularmanipulator$request(inventory, requestedAmount, containerItems);
    }
}
