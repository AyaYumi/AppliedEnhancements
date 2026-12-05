package com.appliedenhancements.network;

import com.appliedenhancements.ae2.GridPlanningMenu;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Player;

public record GridPlanningMenuPayload(int containerId, boolean enabled) {
    public static final PacketCodec<FriendlyByteBuf, GridPlanningMenuPayload> STREAM_CODEC = PacketCodec.of(
            (buf, packet) -> {
                buf.writeVarInt(packet.containerId);
                buf.writeBoolean(packet.enabled);
            }, buf -> new GridPlanningMenuPayload(buf.readVarInt(), buf.readBoolean()));

    public static void handle(GridPlanningMenuPayload payload, Player player) {
        var menu = player.containerMenu;
        if (menu.containerId == payload.containerId && menu instanceof GridPlanningMenu bridge) {
            bridge.appliedenhancements$setCanPlan(payload.enabled);
        }
    }
}
