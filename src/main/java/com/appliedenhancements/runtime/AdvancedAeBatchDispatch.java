package com.appliedenhancements.runtime;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.energy.IEnergyService;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.crafting.inv.ListCraftingInventory;
import appeng.me.service.CraftingService;
import com.appliedenhancements.api.AelisCycleRuntimeController;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/** AdvancedAE owns the task map, return observer and tick budget; AELIS owns the batch transaction. */
public final class AdvancedAeBatchDispatch {
    private AdvancedAeBatchDispatch() {}

    public interface OrderCompletion {
        void appliedenhancements$recordBatchOrderOutputs(IPatternDetails pattern, long crafts);
    }

    // The bypass guard still needs the live job identity when another ledger field is incompatible.
    private static final ClassValue<Field> JOB = new ClassValue<>() {
        @Override protected Field computeValue(Class<?> type) {
            try {
                return Access.field(type, "job");
            } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
                AelisPlanningLog.warning("quantum_job_api", "Could not bind AdvancedAE job identity", incompatible);
                return null;
            }
        }
    };

    public static @Nullable Object currentJob(Object logic) {
        var field = JOB.get(logic.getClass());
        return field == null ? null : Access.get(field, logic);
    }

    private static final ClassValue<Access> ACCESS = new ClassValue<>() {
        @Override protected Access computeValue(Class<?> type) {
            try {
                return new Access(type);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
                AelisPlanningLog.warning("quantum_batch_api", "AdvancedAE batch ledgers are incompatible", incompatible);
                return null;
            }
        }
    };

    /** Returns one consumed push slot, zero to try the host path, or a negative result on a fault. */
    public static int execute(Object logic, @Nullable Object job, @Nullable AelisCycleRuntimeController runtime, UUID jobId,
            ListCraftingInventory stock, int budget, CraftingService service, IEnergyService energy,
            Level level, Consumer<AEKey> changed, Runnable accounted, Runnable suspend) {
        if (budget <= 0 || job == null || !AelisJobBatchDispatch.available()) return 0;
        var access = ACCESS.get(logic.getClass());
        if (access == null) return 0;
        Object cpu = Access.get(access.cpu, logic);
        try {
            var waiting = ((ListCraftingInventory) Access.get(access.waiting, job)).list;
            @SuppressWarnings("unchecked")
            var tasks = (Map<IPatternDetails, ?>) Access.get(access.tasks, job);
            for (var task : tasks.entrySet()) {
                var progress = task.getValue();
                var pattern = task.getKey();
                long remaining = access.count(progress);
                if (remaining < 2 || runtime != null && !runtime.canDispatch(pattern.getDefinition(), java.util.Set.of())) continue;
                long crafts = AelisJobBatchDispatch.tryPattern(runtime, pattern, stock, waiting, remaining,
                        service.getProviders(pattern), jobId, energy, level, (accepted, outputs, remainders) -> {
                            if (access.debit(progress, accepted) == 0) tasks.remove(pattern, progress);
                            accounted.run();
                            var tracker = Access.get(access.tracker, job);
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
                    if (currentJob(logic) == job) {
                        ((OrderCompletion) logic).appliedenhancements$recordBatchOrderOutputs(pattern, crafts);
                    }
                    return 1;
                }
                if (currentJob(logic) != job) return 0;
            }
            return 0;
        } catch (RuntimeException | LinkageError failure) {
            if (currentJob(logic) == job) suspend.run();
            access.invoke(access.markDirty, cpu);
            AelisPlanningLog.error("Suspended AdvancedAE AELIS batch dispatch: {}", failure.toString());
            return -1;
        }
    }

    private static final class Access {
        final Field cpu, tasks, waiting, tracker, value;
        final Method addMax, markDirty;

        Access(Class<?> logicType) throws ReflectiveOperationException {
            cpu = field(logicType, "cpu");
            var jobType = JOB.get(logicType).getType();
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
            for (Class<?> type = owner; type != null; type = type.getSuperclass()) {
                try {
                    var field = type.getDeclaredField(name);
                    field.setAccessible(true);
                    return field;
                } catch (NoSuchFieldException inherited) {
                    // The optional logic may inherit the standard scheduler unchanged.
                }
            }
            throw new NoSuchFieldException(owner.getName() + "." + name);
        }

        static Object get(Field field, Object owner) {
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
