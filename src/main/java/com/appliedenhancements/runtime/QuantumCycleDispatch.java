package com.appliedenhancements.runtime;

import appeng.api.networking.energy.IEnergyService;
import appeng.me.service.CraftingService;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.Level;

/** Implemented by AdvancedAE CPU logic, not by other users of ECO's external dispatcher. */
public interface QuantumCycleDispatch {
    boolean appliedenhancements$requiresOrderedDispatch();

    int appliedenhancements$dispatchTick(int maxPatterns, CraftingService service, IEnergyService energy,
            Level level, Operation<Integer> original);
}
