package com.appliedenhancements.runtime;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.stacks.KeyCounter;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.UUID;

/** Optional NeoECOAE parallel provider API, shared by the 21.2 and 21.3 lines. */
final class NeoEcoParallelBatch {
    private static final String API = "cn.dancingsnow.neoecoae.api.me.provider.ECOParallelCraftingProvider";
    private static final NeoEcoParallelBatch INSTANCE = load();
    private final MethodHandle find;
    private final MethodHandle blocking;
    private final MethodHandle available;
    private final MethodHandle push;

    private NeoEcoParallelBatch(Class<?> provider, Class<?> registry, Class<?> blockingApi) throws ReflectiveOperationException {
        var lookup = MethodHandles.publicLookup();
        find = lookup.findStatic(registry, "find", MethodType.methodType(provider, Object.class))
                .asType(MethodType.methodType(Object.class, Object.class));
        blocking = lookup.findStatic(blockingApi, "isEnabled", MethodType.methodType(boolean.class, ICraftingProvider.class));
        available = lookup.findVirtual(provider, "eco$getAvailableParallelSlots", MethodType.methodType(int.class))
                .asType(MethodType.methodType(int.class, Object.class));
        push = lookup.findVirtual(provider, "eco$pushPatternBatch", MethodType.methodType(boolean.class,
                IPatternDetails.class, KeyCounter[].class, long.class, UUID.class))
                .asType(MethodType.methodType(boolean.class, Object.class,
                        IPatternDetails.class, KeyCounter[].class, long.class, UUID.class));
    }

    static NeoEcoParallelBatch api() { return INSTANCE; }

    Object find(ICraftingProvider provider) {
        try {
            return find.invokeExact((Object) provider);
        } catch (Throwable failure) {
            throw unchecked(failure);
        }
    }

    boolean isBlocking(ICraftingProvider provider) {
        try {
            return (boolean) blocking.invokeExact(provider);
        } catch (Throwable failure) {
            if (failure instanceof Error error && !(error instanceof LinkageError)) throw error;
            AelisPlanningLog.warning("neoeco_parallel_blocking", "Could not read provider blocking mode; deferring to host", failure);
            return true;
        }
    }

    int available(Object provider) {
        try {
            return (int) available.invokeExact(provider);
        } catch (Throwable failure) {
            throw unchecked(failure);
        }
    }

    void push(Object provider, IPatternDetails pattern, KeyCounter[] inputs, long crafts, UUID jobId, Runnable own) {
        boolean accepted;
        try {
            accepted = (boolean) push.invokeExact(provider, pattern, inputs, crafts, jobId);
        } catch (Throwable failure) {
            // Only a false return proves non-ownership. Do not refund or redispatch on an
            // exception: ECO providers can notify listeners after enqueueing the batch.
            own.run();
            throw unchecked(failure);
        }
        if (accepted) own.run();
    }

    private static NeoEcoParallelBatch load() {
        var loader = NeoEcoParallelBatch.class.getClassLoader();
        try {
            Class<?> provider;
            try {
                provider = Class.forName(API, false, loader);
            } catch (ClassNotFoundException absent) {
                return null;
            }
            Class<?> blockingApi;
            try {
                blockingApi = Class.forName("cn.dancingsnow.neoecoae.integration.ae2.ECOExternalProviderBlocking", false, loader);
            } catch (ClassNotFoundException pre213) {
                blockingApi = Class.forName("cn.dancingsnow.neoecoae.compat.ae2.ECOExternalProviderBlocking", false, loader);
            }
            return new NeoEcoParallelBatch(provider, Class.forName(API + "s", false, loader), blockingApi);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            AelisPlanningLog.warning("neoeco_parallel_api", "NeoECOAE parallel provider API is incompatible", incompatible);
            return null;
        }
    }

    private static RuntimeException unchecked(Throwable failure) {
        if (failure instanceof Error error) throw error;
        if (failure instanceof RuntimeException runtime) return runtime;
        return new IllegalStateException(failure);
    }
}
