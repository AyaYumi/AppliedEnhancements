package com.appliedenhancements.ae2;

import com.appliedenhancements.api.AelisPlannerControlApi;

/** The server decides eligibility for the grid behind this particular crafting terminal. */
public interface GridPlanningMenu {
    boolean appliedenhancements$canPlan();
    void appliedenhancements$setCanPlan(boolean enabled);

    static boolean enabled(Object menu) {
        return menu instanceof GridPlanningMenu bridge ? bridge.appliedenhancements$canPlan()
                : AelisPlannerControlApi.isEnabled(null);
    }
}
