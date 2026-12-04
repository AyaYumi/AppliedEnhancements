package com.appliedenhancements.network;

import com.appliedenhancements.AppliedEnhancements;
import com.appliedenhancements.ae2.GridPlanningMenu;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public record GridPlanningMenuPayload(int containerId, boolean enabled) implements CustomPacketPayload {
    public static final Type<GridPlanningMenuPayload> TYPE = new Type<>(AppliedEnhancements.id("grid_planning_menu"));
    public static final StreamCodec<ByteBuf, GridPlanningMenuPayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, GridPlanningMenuPayload::containerId,
            ByteBufCodecs.BOOL, GridPlanningMenuPayload::enabled, GridPlanningMenuPayload::new);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }

    public static void handle(GridPlanningMenuPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            var menu = context.player().containerMenu;
            if (menu.containerId == payload.containerId && menu instanceof GridPlanningMenu bridge) {
                bridge.appliedenhancements$setCanPlan(payload.enabled);
            }
        });
    }
}
