package com.appliedenhancements.runtime;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.crafting.inv.ListCraftingInventory;
import com.appliedenhancements.api.AelisCycleRuntimeController;
import java.util.ArrayList;
import java.util.function.Supplier;
import org.jetbrains.annotations.Nullable;

/** Binds protected provider views and the standard executor's job identity to one CPU pass. */
public final class AelisCycleDispatchScope implements AutoCloseable {
    private static final ThreadLocal<AelisCycleDispatchScope> CURRENT = new ThreadLocal<>();
    private final AelisCycleDispatchScope previous;
    private final Supplier<AelisCycleRuntimeController> runtime;
    private final @Nullable Object standardJob;
    private final @Nullable ListCraftingInventory fallbackStock;

    private AelisCycleDispatchScope(Supplier<AelisCycleRuntimeController> runtime, @Nullable Object standardJob,
            @Nullable ListCraftingInventory fallbackStock) {
        this.runtime = runtime == null ? () -> null : runtime;
        this.standardJob = standardJob;
        this.fallbackStock = fallbackStock;
        previous = CURRENT.get();
        CURRENT.set(this);
    }

    public static AelisCycleDispatchScope open(Supplier<AelisCycleRuntimeController> runtime) {
        return open(runtime, null, null);
    }

    /** Bind only a standard host's tagged job. Stock is ignored unless the live job field is unavailable. */
    public static AelisCycleDispatchScope open(Supplier<AelisCycleRuntimeController> runtime,
            @Nullable Object standardJob, @Nullable ListCraftingInventory fallbackStock) {
        return new AelisCycleDispatchScope(runtime, standardJob, fallbackStock);
    }

    /** ECO 21.3 no longer passes the logic object. Never borrow a marker from another CPU or job. */
    public static boolean usesStandardWorkLoop(@Nullable Object job, ListCraftingInventory stock) {
        if (job == null) return false;
        var scope = CURRENT.get();
        return scope != null
                && (scope.standardJob != null ? scope.standardJob == job
                        : scope.fallbackStock != null && scope.fallbackStock == stock);
    }

    public static AelisCycleDispatchScope open(AelisCycleRuntimeController runtime) {
        return open(() -> runtime);
    }

    public static AelisCycleRuntimeController currentRuntime() {
        var current = CURRENT.get();
        return current == null ? null : current.runtime.get();
    }

    public static Iterable<ICraftingProvider> providers(
            IPatternDetails pattern, Iterable<ICraftingProvider> providers) {
        var current = CURRENT.get();
        var runtime = current == null ? null : current.runtime.get();
        if (runtime == null) return providers;
        boolean cycleBatching = runtime.currentStep()
                .filter(step -> step.patternDefinition()
                        .equals(pattern.getDefinition()))
                .isPresent();
        if (!cycleBatching) return providers;
        var wrapped = new ArrayList<ICraftingProvider>();
        for (var provider : providers) {
            wrapped.add(AelisSmartCycleBatchProvider.wrap(provider, pattern));
        }
        return wrapped;
    }

    @Override
    public void close() {
        if (previous == null) CURRENT.remove();
        else CURRENT.set(previous);
    }
}
