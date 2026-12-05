package com.appliedenhancements.runtime;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.Level;

/** Internal link between the outer tick call-site hook and the native CPU cycle state. */
public interface NativeCycleTickDispatch {
    int appliedenhancements$dispatchTick(Level level, Operation<Integer> original, Object... arguments);
}
