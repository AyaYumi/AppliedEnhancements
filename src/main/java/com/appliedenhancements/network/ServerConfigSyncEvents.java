package com.appliedenhancements.network;

import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.server.ServerLifecycleHooks;
import org.jetbrains.annotations.ApiStatus;

/** Sends the authoritative server settings on login and after live config reloads. */
@ApiStatus.Internal
public final class ServerConfigSyncEvents {
    private ServerConfigSyncEvents() {
    }

    public static void register() {
        MinecraftForge.EVENT_BUS.addListener(ServerConfigSyncEvents::onPlayerLoggedIn);
    }

    private static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            NetworkHandler.sendToPlayer(player, ServerConfigSyncPayload.currentServerValues());
        }
    }

    public static void syncCurrentSettings() {
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) {
            return;
        }
        server.execute(() -> {
            var payload = ServerConfigSyncPayload.currentServerValues();
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                NetworkHandler.sendToPlayer(player, payload);
            }
        });
    }
}
