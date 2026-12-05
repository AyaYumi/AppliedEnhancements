package com.appliedenhancements.api;

import appeng.api.networking.IGrid;
import appeng.crafting.CraftingCalculation;
import com.appliedenhancements.config.PlannerIntegration;
import com.appliedenhancements.network.ServerConfigSyncEvents;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;
import org.jetbrains.annotations.Nullable;

/** Controls AELIS integration during mod startup or while a game is running. */
public final class AelisPlannerControlApi {
    private static final CopyOnWriteArrayList<Predicate<IGrid>> GRID_PROVIDERS = new CopyOnWriteArrayList<>();

    private AelisPlannerControlApi() {}

    /** Returns the effective AELIS state, including the connected server's setting on a client. */
    public static boolean isEnabled() {
        return PlannerIntegration.enabled();
    }

    /** Register during common setup. When providers are installed, only grids accepted by a provider use AELIS. */
    public static void registerGridProvider(Predicate<IGrid> provider) {
        GRID_PROVIDERS.addIfAbsent(Objects.requireNonNull(provider));
    }

    /** Checks the live grid on the server thread. With no providers, the global setting applies. */
    public static boolean isEnabled(@Nullable IGrid grid) {
        if (GRID_PROVIDERS.isEmpty()) return isEnabled();
        if (grid != null) {
            for (var provider : GRID_PROVIDERS) {
                if (provider.test(grid)) return true;
            }
        }
        return false;
    }

    /**
     * Reads the AELIS admission snapshot after the calculation constructor has returned.
     * Later runtime setting changes preserve this value. Individual attempts can still
     * fall back to AE2. Null or a calculation without the admission bridge returns false.
     *
     * @since 1.2.0
     */
    public static boolean isAelisAdmitted(CraftingCalculation calculation) {
        return (Object) calculation instanceof AelisCalculationAdmission admission
                && admission.aelis$isAelisAdmitted();
    }

    /**
     * Overrides AELIS for this process without editing the config file. Call during mod
     * startup or on the logical server thread before beginning an exact crafting request.
     * The server broadcasts the new state; the next common config reload replaces the override.
     * A remote client cannot use this method to change the server's setting.
     */
    public static void setEnabled(boolean enabled) {
        PlannerIntegration.enableFromApi(enabled);
        ServerConfigSyncEvents.syncCurrentSettings();
    }
}
