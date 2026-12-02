package com.appliedenhancements.runtime;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.energy.IEnergyService;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.crafting.inv.ListCraftingInventory;
import appeng.me.service.CraftingService;
import com.appliedenhancements.api.AelisCpuBatchExecutor;
import com.appliedenhancements.api.AelisCycleRuntimeController;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.world.level.Level;

/** AdvancedAE owns the task map, return observer and tick budget; AELIS owns the batch transaction. */
public final class AdvancedAeBatchDispatch {
    private AdvancedAeBatchDispatch() {}

    public interface OrderCompletion {
        void appliedenhancements$recordBatchOrderOutputs(IPatternDetails pattern, long crafts);
    }

    private static final ClassValue<Access> ACCESS = new ClassValue<>() {
        @Override protected Access computeValue(Class<?> type) {
            try {
                return new Access(type);
            } catch (ReflectiveOperationException | LinkageError incompatible) {
                AelisPlanningLog.warning("quantum_batch_api", "AdvancedAE batch ledgers are incompatible", incompatible);
                return null;
            }
        }
    };

    /** One accepted batch per pass. A negative result suppresses fallback after a dispatch fault. */
    public static int execute(Object logic, AelisCycleRuntimeController runtime, UUID jobId,
            ListCraftingInventory stock, int budget, CraftingService service, IEnergyService energy,
            Level level, Consumer<AEKey> changed, Runnable suspend) {
        if (budget < 2) return 0;
        var eco = NeoEcoParallelBatch.api();
        if (eco == null) return 0;
        var access = ACCESS.get(logic.getClass());
        if (access == null) return 0;
        Object job = access.get(access.job, logic);
        if (job == null) return 0;
        Object cpu = access.get(access.cpu, logic);
        var waiting = ((ListCraftingInventory) access.get(access.waiting, job)).list;
        @SuppressWarnings("unchecked")
        var tasks = (Map<IPatternDetails, ?>) access.get(access.tasks, job);
        try {
            for (var task : tasks.entrySet()) {
                var progress = task.getValue();
                long maximum = Math.min(budget, access.count(progress));
                var pattern = task.getKey();
                if (maximum < 2 || !runtime.canDispatch(pattern.getDefinition(), java.util.Set.of())) continue;
                for (var provider : service.getProviders(pattern)) {
                    var parallel = eco.find(provider);
                    if (parallel == null) continue;
                    long limit = Math.min(maximum, eco.available(parallel));
                    if (limit < 2) continue;
                    long crafts = AelisCpuBatchExecutor.tryDispatch(runtime, pattern, stock, waiting, level,
                            limit, energy, (details, inputs, count, own) -> eco.push(parallel, details, inputs, count, jobId, own),
                            (accepted, outputs, remainders) -> {
                                long left = access.debit(progress, accepted);
                                if (left == 0) tasks.remove(pattern, progress);
                                var tracker = access.get(access.tracker, job);
                                for (var entry : remainders) {
                                    access.invoke(access.addMax, tracker, entry.getLongValue(), entry.getKey().getType());
                                }
                                access.invoke(access.markDirty, cpu);
                                for (var entry : outputs) changed.accept(entry.getKey());
                                for (var entry : remainders) {
                                    if (outputs.get(entry.getKey()) == 0) changed.accept(entry.getKey());
                                }
                            });
                    if (crafts > 0) {
                        ((OrderCompletion) logic).appliedenhancements$recordBatchOrderOutputs(pattern, crafts);
                        return (int) crafts;
                    }
                }
            }
            return 0;
        } catch (RuntimeException | LinkageError failure) {
            if (access.get(access.job, logic) == job) suspend.run();
            access.invoke(access.markDirty, cpu);
            AelisPlanningLog.error("Suspended AdvancedAE AELIS batch dispatch: {}", failure.toString());
            return -1;
        }
    }

    private static final class Access {
        final Field job, cpu, tasks, waiting, tracker, value;
        final Method addMax, markDirty;

        Access(Class<?> logicType) throws ReflectiveOperationException {
            job = field(logicType, "job");
            cpu = field(logicType, "cpu");
            var jobType = job.getType();
            tasks = field(jobType, "tasks");
            waiting = field(jobType, "waitingFor");
            tracker = field(jobType, "timeTracker");
            var progress = Class.forName(jobType.getName() + "$TaskProgress", false, jobType.getClassLoader());
            value = field(progress, "value");
            addMax = tracker.getType().getDeclaredMethod("addMaxItems", long.class, AEKeyType.class);
            addMax.setAccessible(true);
            markDirty = cpu.getType().getMethod("markDirty");
        }

        private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
            var field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        }

        Object get(Field field, Object owner) {
            try {
                return field.get(owner);
            } catch (IllegalAccessException inaccessible) {
                throw new IllegalStateException(inaccessible);
            }
        }

        long count(Object task) {
            try {
                return value.getLong(task);
            } catch (IllegalAccessException inaccessible) {
                throw new IllegalStateException(inaccessible);
            }
        }

        long debit(Object task, long crafts) {
            try {
                long left = value.getLong(task) - crafts;
                value.setLong(task, left);
                return left;
            } catch (IllegalAccessException inaccessible) {
                throw new IllegalStateException(inaccessible);
            }
        }

        void invoke(Method method, Object owner, Object... args) {
            try {
                method.invoke(owner, args);
            } catch (ReflectiveOperationException inaccessible) {
                throw new IllegalStateException(inaccessible);
            }
        }
    }
}
