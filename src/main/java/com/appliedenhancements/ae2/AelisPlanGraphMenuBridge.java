package com.appliedenhancements.ae2;

import com.appliedenhancements.network.AelisPlanGraphPayload;
import com.appliedenhancements.plan.AelisCyclePreview;
import com.appliedenhancements.plan.AelisPlanGraph;

/** Internal menu-scoped, on-demand graph transfer. Null means no response yet. */
public interface AelisPlanGraphMenuBridge {
    AelisPlanGraph appliedenhancements$getPlanGraph();
    AelisCyclePreview appliedenhancements$getCyclePreview();
    void appliedenhancements$requestPlanGraph();
    void appliedenhancements$sendPlanGraph(int request);
    void appliedenhancements$acceptPlanGraph(int request, AelisPlanGraph graph);
    void appliedenhancements$acceptCyclePreview(int request, AelisCyclePreview preview);
    /** Returns a complete encoded response, or null while pending or ignored. */
    byte[] appliedenhancements$acceptPlanGraphPart(AelisPlanGraphPayload.Part part);
}
