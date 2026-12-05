package com.appliedenhancements.network;

import appeng.menu.AEBaseMenu;
import com.appliedenhancements.Config;
import com.appliedenhancements.CraftingOrderMode;
import com.appliedenhancements.ae2.GridPlanningMenu;
import com.appliedenhancements.config.PlannerIntegration;
import org.jetbrains.annotations.ApiStatus;

/** Client view of server-authoritative settings used by client-side menus. */
@ApiStatus.Internal
public final class ServerConfigSyncState {
    private static volatile Values synchronizedValues;
    public static boolean isBigIntegerEnabled() {
        return PlannerIntegration.enabled() && current().craftingOrderMode().supportsBigInteger();
    }

    private ServerConfigSyncState() {
    }

    public static boolean isLongRangeCraftingEnabled() {
        return PlannerIntegration.enabled() && current().craftingOrderMode().isEnabled();
    }

    public static CraftingOrderMode craftingOrderMode(AEBaseMenu menu) {
        return GridPlanningMenu.enabled(menu) ? current().craftingOrderMode() : CraftingOrderMode.DISABLED;
    }

    public static long getMaxCraftingOrderAmount() {
        return Long.MAX_VALUE;
    }

    public static boolean isProgressDisplayEnabled(AEBaseMenu menu) {
        return GridPlanningMenu.enabled(menu) && current().progressDisplayEnabled();
    }

    public static boolean isProgressDisplayEnabled() {
        return PlannerIntegration.enabled() && current().progressDisplayEnabled();
    }

    public static boolean isInfiniteStorageLimitBypassEnabled() {
        return PlannerIntegration.enabled() && current().infiniteStorageLimitBypassEnabled();
    }

    static void accept(ServerConfigSyncPayload payload, boolean integrated) {
        synchronizedValues = new Values(payload.craftingOrderMode(), payload.progressDisplayEnabled(),
                payload.infiniteStorageLimitBypassEnabled());
        // The integrated server already shares the local value. Do not let an older packet roll it back.
        if (!integrated) PlannerIntegration.applyServerValue(payload.plannerEnabled());
    }

    static void reset() {
        synchronizedValues = null;
        PlannerIntegration.applyServerValue(null);
    }

    static Values currentOr(Values fallback) {
        Values synchronizedSnapshot = synchronizedValues;
        return synchronizedSnapshot != null ? synchronizedSnapshot : fallback;
    }

    private static Values current() {
        Values synchronizedSnapshot = synchronizedValues;
        if (synchronizedSnapshot != null) {
            return synchronizedSnapshot;
        }
        return new Values(
                Config.MAX_CRAFTING_ORDER_AMOUNT.get(),
                Config.ENABLE_PROGRESS_DISPLAY.get(),
                Config.ENABLE_INFINITE_STORAGE_LIMIT_BYPASS.get());
    }

    record Values(CraftingOrderMode craftingOrderMode,
            boolean progressDisplayEnabled, boolean infiniteStorageLimitBypassEnabled) {
        Values {
            if (craftingOrderMode == null) {
                throw new IllegalArgumentException("Crafting order mode must be present");
            }
        }
    }
}
