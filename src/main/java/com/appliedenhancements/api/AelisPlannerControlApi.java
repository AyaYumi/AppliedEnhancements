package com.appliedenhancements.api;

import appeng.crafting.CraftingCalculation;
import com.appliedenhancements.config.PlannerIntegration;
import com.appliedenhancements.network.ServerConfigSyncEvents;

/** Controls AELIS integration during mod startup or while a game is running. */
public final class AelisPlannerControlApi {
    private AelisPlannerControlApi() {}

    /** Returns the effective AELIS state, including the connected server's setting on a client. */
    public static boolean isEnabled() {
        return PlannerIntegration.enabled();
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
