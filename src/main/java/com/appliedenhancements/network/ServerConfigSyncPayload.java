package com.appliedenhancements.network;

import com.appliedenhancements.Config;
import com.appliedenhancements.CraftingOrderMode;
import net.minecraft.network.FriendlyByteBuf;
import org.jetbrains.annotations.ApiStatus;

/** Server-authoritative feature settings needed by client-side crafting screens. */
@ApiStatus.Internal
public record ServerConfigSyncPayload(
        int craftingOrderModeId,
        boolean progressDisplayEnabled,
        boolean infiniteStorageLimitBypassEnabled, boolean plannerEnabled) {
    public static final PacketCodec<FriendlyByteBuf, ServerConfigSyncPayload> STREAM_CODEC = PacketCodec.of(
            (buffer, value) -> {
                buffer.writeVarInt(value.craftingOrderModeId());
                buffer.writeBoolean(value.progressDisplayEnabled());
                buffer.writeBoolean(value.infiniteStorageLimitBypassEnabled());
                buffer.writeBoolean(value.plannerEnabled());
            }, buffer -> new ServerConfigSyncPayload(buffer.readVarInt(), buffer.readBoolean(),
                    buffer.readBoolean(), buffer.readBoolean()));

    public ServerConfigSyncPayload {
        CraftingOrderMode.fromId(craftingOrderModeId);
    }

    public CraftingOrderMode craftingOrderMode() {
        return CraftingOrderMode.fromId(craftingOrderModeId);
    }

    public static ServerConfigSyncPayload currentServerValues() {
        return new ServerConfigSyncPayload(
                Config.MAX_CRAFTING_ORDER_AMOUNT.get().id(),
                Config.ENABLE_PROGRESS_DISPLAY.get(),
                Config.ENABLE_INFINITE_STORAGE_LIMIT_BYPASS.get(),
                com.appliedenhancements.config.PlannerIntegration.enabled());
    }

    public static void handle(ServerConfigSyncPayload payload, net.minecraft.world.entity.player.Player receivingPlayer) {
        ServerConfigSyncState.accept(payload, net.minecraft.client.Minecraft.getInstance().hasSingleplayerServer());
    }
}
