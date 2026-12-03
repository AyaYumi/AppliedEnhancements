package com.appliedenhancements.api;

import org.jetbrains.annotations.Nullable;

/** Live access to the current job controller, including restored jobs. @since 1.2.0 */
public interface AelisCycleRuntimeAccess {
    /** Returns the live controller, or null when the current job has no cycle runtime. */
    @Nullable AelisCycleRuntimeController aelis$getCycleRuntime();
}
