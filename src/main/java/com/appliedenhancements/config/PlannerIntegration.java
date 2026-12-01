package com.appliedenhancements.config;

import java.nio.file.Path;
import net.neoforged.fml.loading.FMLConfig;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.LoggerFactory;

/** Process-wide switch. Mixin selection precedes the COMMON config load; never re-read it mid-session. */
public final class PlannerIntegration {
    private static final boolean ENABLED = readStartupMode();

    private PlannerIntegration() {}

    public static boolean enabled() {
        return ENABLED;
    }

    private static boolean readStartupMode() {
        Path game = FMLPaths.GAMEDIR.get();
        Path config = FMLPaths.CONFIGDIR.get();
        // Standalone API hosts have no ModLauncher paths. Use the same layout as a game instance.
        try {
            return ConfigFileMigration.readStartupMode(config != null ? config : Path.of("config"),
                    game != null ? game.resolve(FMLConfig.defaultConfigPath()) : Path.of("defaultconfigs"));
        } catch (RuntimeException invalid) {
            LoggerFactory.getLogger("appliedenhancements").error(
                    "Cannot read startup configuration; leaving AE2 integration disabled: {}",
                    invalid.toString().replace('\r', ' ').replace('\n', ' '));
            return false;
        }
    }
}
