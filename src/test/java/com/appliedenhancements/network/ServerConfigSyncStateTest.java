package com.appliedenhancements.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.appliedenhancements.CraftingOrderMode;
import com.appliedenhancements.config.PlannerIntegration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ServerConfigSyncStateTest {
    @AfterEach
    void clearServerSnapshot() {
        ServerConfigSyncState.reset();
    }

    @Test
    void usesLocalValuesBeforeAHandshake() {
        var local = new ServerConfigSyncState.Values(CraftingOrderMode.DISABLED, true, false);

        assertEquals(local, ServerConfigSyncState.currentOr(local));
    }

    @Test
    void serverHandshakeOverridesLocalValues() {
        var local = new ServerConfigSyncState.Values(CraftingOrderMode.DISABLED, false, false);

        ServerConfigSyncState.accept(new ServerConfigSyncPayload(CraftingOrderMode.LONG_MAX, true, true, true), false);

        assertEquals(
                new ServerConfigSyncState.Values(CraftingOrderMode.LONG_MAX, true, true),
                ServerConfigSyncState.currentOr(local));
        assertEquals(true, ServerConfigSyncState.isInfiniteStorageLimitBypassEnabled());
    }

    @Test
    void remoteSwitchOverridesLocalUntilDisconnect() {
        PlannerIntegration.applyConfig(true, true);
        try {
            ServerConfigSyncState.accept(new ServerConfigSyncPayload(CraftingOrderMode.BIG_INTEGER, true, true, false), false);
            assertFalse(PlannerIntegration.enabled());
            assertFalse(ServerConfigSyncState.isBigIntegerEnabled());
            ServerConfigSyncState.accept(new ServerConfigSyncPayload(CraftingOrderMode.BIG_INTEGER, true, true, true), false);
            assertTrue(ServerConfigSyncState.isBigIntegerEnabled());
            ServerConfigSyncState.accept(new ServerConfigSyncPayload(CraftingOrderMode.BIG_INTEGER, true, true, false), false);
            ServerConfigSyncState.reset();
            assertTrue(PlannerIntegration.enabled());
        } finally {
            PlannerIntegration.applyConfig(false, true);
        }
    }
}
