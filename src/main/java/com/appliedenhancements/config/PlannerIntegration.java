package com.appliedenhancements.config;

import java.nio.file.Path;
import net.minecraftforge.fml.loading.FMLPaths;

/** Runtime AELIS switch shared by mixins, APIs, and connected clients. */
public final class PlannerIntegration {
    private static volatile boolean localEnabled = ConfigFileMigration.readStartupMode(
            FMLPaths.CONFIGDIR.get() != null ? FMLPaths.CONFIGDIR.get() : Path.of("config"),
            FMLPaths.GAMEDIR.get() != null ? FMLPaths.GAMEDIR.get().resolve("defaultconfigs") : Path.of("defaultconfigs"));
    private static volatile Boolean serverValue;
    private static boolean apiOverride;
    private static final ThreadLocal<PlanningScope> PLANNING = new ThreadLocal<>();

    private PlannerIntegration() {}

    public static boolean enabled() {
        var remote = serverValue;
        return remote != null ? remote : localEnabled;
    }

    /** API overrides take precedence over the initial config load, then yield to a later config reload. */
    public static synchronized void enableFromApi(boolean value) {
        apiOverride = true;
        localEnabled = value;
    }

    /** Applies the loaded common config. Initial loading preserves an earlier mod API request. */
    public static synchronized void applyConfig(boolean value, boolean reload) {
        if (reload) apiOverride = false;
        if (!apiOverride) localEnabled = value;
    }

    /** A remote server never changes the local setting. Integrated servers share the local setting. */
    public static void applyServerValue(Boolean value) {
        serverValue = value;
    }

    /** A calculation keeps the mode it was admitted with, including during config reloads. */
    public static boolean planningEnabled() {
        var scope = PLANNING.get();
        return scope != null ? scope.enabled : enabled();
    }

    public static boolean inAelisCalculation() {
        var scope = PLANNING.get();
        return scope != null && scope.enabled;
    }

    public static final class PlanningScope implements AutoCloseable {
        private final PlanningScope previous = PLANNING.get();
        private final boolean enabled;

        public PlanningScope(boolean enabled) {
            this.enabled = enabled;
            PLANNING.set(this);
        }

        @Override
        public void close() {
            if (previous == null) PLANNING.remove();
            else PLANNING.set(previous);
        }
    }
}
