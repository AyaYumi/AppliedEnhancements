package com.appliedenhancements.api;

import appeng.api.networking.crafting.*;
import appeng.api.stacks.*;
import appeng.crafting.CraftingCalculation;
import com.appliedenhancements.config.PlannerIntegration;
import com.appliedenhancements.runtime.ExactRequestScope;
import java.math.BigInteger;
import java.util.concurrent.*;
import net.minecraft.world.level.Level;

/**
 * Asynchronous exact planning with no CPU whitelist or pre-submission capability check.
 * Both overloads throw {@link IllegalStateException} synchronously if planner integration
 * is disabled, without starting a native job with a narrowed amount. To request
 * a representable amount in that mode, use AE2's native crafting service directly.
 */
public final class AelisExactCraftingService {
    private static final class Workers {
        static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(2, task -> {
            var thread = new Thread(task, "AELIS Exact Calculator"); thread.setDaemon(true); return thread;
        });
    }
    private AelisExactCraftingService() {}

    /** Call on the server thread: the calculation constructor snapshots the network here. */
    public static Future<ICraftingPlan> begin(Level level, ICraftingSimulationRequester requester,
            AEKey output, BigInteger amount) {
        requireEnabled(level, requester);
        return beginEnabled(level, requester, AelisCraftingRequest.of(output, amount));
    }

    /** Begins an exact calculation from the shared validated request object. */
    public static Future<ICraftingPlan> begin(Level level, ICraftingSimulationRequester requester,
            AelisCraftingRequest request) {
        requireEnabled(level, requester);
        return beginEnabled(level, requester, request);
    }

    private static void requireEnabled(Level level, ICraftingSimulationRequester requester) {
        if (AelisPlannerControlApi.isEnabled(null)) return;
        if (level != null && !level.isClientSide && level.getServer() != null && level.getServer().isSameThread()
                && requester != null) {
            var node = requester.getGridNode();
            if (node != null && AelisPlannerControlApi.isEnabled(node.getGrid())) return;
        }
        throw new IllegalStateException("AELIS planner integration is disabled");
    }

    private static Future<ICraftingPlan> beginEnabled(Level level, ICraftingSimulationRequester requester,
            AelisCraftingRequest request) {
        java.util.Objects.requireNonNull(request, "request");
        java.util.Objects.requireNonNull(level, "level");
        var exactRequest = new AelisExactRequest(request.amount());
        if (level.isClientSide || level.getServer() == null || !level.getServer().isSameThread())
            throw new IllegalStateException("Exact planning must begin on the server thread");
        if (requester == null || requester.getGridNode() == null)
            throw new IllegalArgumentException("A connected crafting requester is required");
        if (exactRequest.amount().signum() == 0) {
            return CompletableFuture.completedFuture(new appeng.crafting.CraftingPlan(
                    new GenericStack(request.output(), 0), 0, false, false,
                    new KeyCounter(), new KeyCounter(), new KeyCounter(), java.util.Map.of()));
        }
        CraftingCalculation calculation;
        try (var scope = new ExactRequestScope(exactRequest)) {
            calculation = new CraftingCalculation(level, requester.getGridNode().getGrid(), requester,
                    new GenericStack(request.output(), exactRequest.projection()), request.strategy());
        }
        return Workers.EXECUTOR.submit(() -> {
            try (var mode = new PlannerIntegration.PlanningScope(true);
                    var scope = new ExactRequestScope(exactRequest)) {
                var plan = calculation.run();
                if (plan == null) throw new IllegalStateException("Exact calculation returned no plan");
                return AelisCycleExecutionApi.copyMetadata(plan, plan);
            }
        });
    }
}
