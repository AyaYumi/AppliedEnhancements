package com.appliedenhancements.runtime;

import appeng.api.crafting.IPatternDetails;
import com.appliedenhancements.api.AelisCpuBatchExecutor;
import com.appliedenhancements.mixin.ExecutingCraftingTaskProgressAccessor;
import java.lang.invoke.MethodHandles;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.nbt.CompoundTag;
import org.jetbrains.annotations.Nullable;

/** State of one tagged job using AE2's native task, waiting and operation ledgers. */
public final class NativeAelisBatchDispatch {
    /** A rejected/unavailable batch is the only outcome that admits the native single extraction. */
    public static final int NATIVE_SINGLE = -1;

    @FunctionalInterface
    public interface Batch {
        long tryPush(long remaining, AelisCpuBatchExecutor.Accounting accounting);
    }

    private static final String DEFERRED_FINISH = "appliedenhancementsDeferredFinish";
    private static final Function<IPatternDetails, Boolean> DE_VIRTUAL_OUTPUTS = virtualOutputDetector();
    private IdentityHashMap<IPatternDetails, Boolean> virtualOutputs;
    private boolean pushing;
    private boolean accounted;
    private boolean deferredFinish;

    /** DE's native push hook must see every pattern for which it owns virtual completion. */
    public boolean needsNativeCompletion(IPatternDetails pattern) {
        if (DE_VIRTUAL_OUTPUTS == null) return false;
        if (virtualOutputs == null) virtualOutputs = new IdentityHashMap<>();
        return virtualOutputs.computeIfAbsent(pattern, DE_VIRTUAL_OUTPUTS);
    }

    public static boolean hasVirtualOutputs(IPatternDetails pattern) {
        return DE_VIRTUAL_OUTPUTS != null && DE_VIRTUAL_OUTPUTS.apply(pattern);
    }

    private static Function<IPatternDetails, Boolean> virtualOutputDetector() {
        try {
            var adapters = Class.forName("com.fish_dan_.data_energistics.common.crafting.virtual.VirtualCraftingOutputAdapters",
                    false, NativeAelisBatchDispatch.class.getClassLoader());
            var project = adapters.getMethod("project", IPatternDetails.class);
            var hasVirtual = project.getReturnType().getMethod("hasVirtualOutputs");
            var lookup = MethodHandles.publicLookup();
            var detect = MethodHandles.filterReturnValue(lookup.unreflect(project), lookup.unreflect(hasVirtual));
            return pattern -> {
                try {
                    return (boolean) detect.invokeExact(pattern);
                } catch (Throwable failure) {
                    if (failure instanceof Error error && !(error instanceof LinkageError)) throw error;
                    AelisPlanningLog.warning("native_virtual_outputs", "Deferring pattern to Data Energistics", failure);
                    return true;
                }
            };
        } catch (ClassNotFoundException absent) {
            return null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            AelisPlanningLog.warning("native_virtual_outputs_api", "Deferring to incompatible Data Energistics virtual output API", incompatible);
            return pattern -> true;
        }
    }

    public boolean pushing() { return pushing; }
    public boolean deferredFinish() { return deferredFinish; }

    public static @Nullable NativeAelisBatchDispatch read(CompoundTag cpu, boolean legacyCycle) {
        if (!legacyCycle && !cpu.getBoolean(AelisJobBatchDispatch.JOB_TAG)) return null;
        var state = new NativeAelisBatchDispatch();
        state.deferredFinish = cpu.getCompound("job").getBoolean(DEFERRED_FINISH);
        return state;
    }

    public void write(CompoundTag cpu) {
        cpu.putBoolean(AelisJobBatchDispatch.JOB_TAG, true);
        var job = cpu.getCompound("job");
        if (deferredFinish) job.putBoolean(DEFERRED_FINISH, true);
        // A reentrant save during extraction/provider code cannot prove ownership. Preserve both
        // ledgers, but don't automatically reissue this still-ambiguous task when restoring it.
        if (pushing && !accounted) cpu.putBoolean(AelisJobBatchDispatch.SUSPENDED_TAG, true);
    }

    /** Only delay synchronous success. Manual cancellation and ordinary asynchronous completion stay native. */
    public boolean deferFinishDuringPush() {
        if (pushing) deferredFinish = true;
        return pushing;
    }

    public void beginPush() {
        if (pushing) throw new IllegalStateException("Reentrant native AELIS dispatch");
        pushing = true;
        accounted = false;
    }

    public void endPush() { pushing = false; }

    /** Debit the actual loop entry (possibly a projected cycle quota) before any host observers run. */
    public int tryTask(Iterator<?> tasks, ExecutingCraftingTaskProgressAccessor task, Batch batch,
            AelisCpuBatchExecutor.Accounting observe, Consumer<Throwable> suspend) {
        long remaining = task.appliedenhancements$getValue();
        if (remaining < 2) return NATIVE_SINGLE;
        beginPush();
        try {
            long accepted = batch.tryPush(remaining, (crafts, outputs, remainders) -> {
                long left = remaining - crafts;
                task.appliedenhancements$setValue(left);
                accounted = true;
                if (left == 0) tasks.remove();
                // Waiting was reserved before delivery; never post the outputs a second time.
                observe.accepted(crafts, outputs, remainders);
            });
            return accepted == 0 ? NATIVE_SINGLE : 1;
        } catch (RuntimeException | LinkageError failure) {
            suspend.accept(failure);
            return accounted ? 1 : 0;
        } finally {
            endPush();
        }
    }
}
