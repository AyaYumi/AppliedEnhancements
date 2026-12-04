package com.appliedenhancements.network;

import appeng.api.stacks.AEKey;
import com.appliedenhancements.AppliedEnhancements;
import com.appliedenhancements.ae2.AelisPlanGraphMenuBridge;
import com.appliedenhancements.plan.AelisPlanGraph;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.Objects;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public record AelisPlanGraphPayload(int containerId, int request, AelisPlanGraph graph)
        implements CustomPacketPayload {
    public static final int MAX_DIRECT_BYTES = 524_288;
    public static final int PART_BYTES = 262_144;
    private static final int MAX_BYTES = 64 * 1024 * 1024;
    public static final Type<AelisPlanGraphPayload> TYPE = new Type<>(AppliedEnhancements.id("plan_graph"));
    public static final StreamCodec<RegistryFriendlyByteBuf, AelisPlanGraphPayload> STREAM_CODEC =
            StreamCodec.of(AelisPlanGraphPayload::encode, AelisPlanGraphPayload::decode);

    public AelisPlanGraphPayload {
        if (containerId < 0 || request <= 0) throw new IllegalArgumentException("Invalid graph response");
        Objects.requireNonNull(graph, "graph");
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }

    private static void encode(RegistryFriendlyByteBuf buffer, AelisPlanGraphPayload packet) {
        int start = buffer.writerIndex();
        buffer.writeVarInt(packet.containerId);
        buffer.writeVarInt(packet.request);
        buffer.writeBoolean(packet.graph.complete());
        buffer.writeVarInt(packet.graph.root());
        buffer.writeVarInt(packet.graph.keys().size());
        for (var key : packet.graph.keys()) {
            AEKey.writeKey(buffer, key);
            if (buffer.writerIndex() - start > MAX_BYTES) throw new IllegalArgumentException("Graph key data exceeds budget");
        }
        buffer.writeVarInt(packet.graph.edges().size());
        for (var edge : packet.graph.edges()) {
            buffer.writeVarInt(edge.consumer());
            buffer.writeVarInt(edge.input());
            buffer.writeBoolean(edge.alternative());
        }
        if (buffer.writerIndex() - start > MAX_BYTES) throw new IllegalArgumentException("Graph exceeds budget");
    }

    private static AelisPlanGraphPayload decode(RegistryFriendlyByteBuf buffer) {
        if (buffer.readableBytes() > MAX_BYTES) throw new DecoderException("Graph exceeds budget");
        try {
            int menu = buffer.readVarInt();
            int request = buffer.readVarInt();
            boolean complete = buffer.readBoolean();
            int root = buffer.readVarInt();
            int count = buffer.readVarInt();
            if (count < 0 || count > AelisPlanGraph.MAX_NODES) throw new DecoderException("Invalid graph key count");
            var keys = new ArrayList<AEKey>(count);
            for (int i = 0; i < count; i++) keys.add(Objects.requireNonNull(AEKey.readKey(buffer)));
            int edgeCount = buffer.readVarInt();
            if (edgeCount < 0 || edgeCount > AelisPlanGraph.MAX_EDGES) throw new DecoderException("Invalid graph edge count");
            var edges = new ArrayList<AelisPlanGraph.Edge>(edgeCount);
            for (int i = 0; i < edgeCount; i++) edges.add(new AelisPlanGraph.Edge(
                    buffer.readVarInt(), buffer.readVarInt(), buffer.readBoolean()));
            return new AelisPlanGraphPayload(menu, request, new AelisPlanGraph(keys, edges, root, complete));
        } catch (IllegalArgumentException | NullPointerException | IndexOutOfBoundsException failure) {
            throw new DecoderException("Invalid plan graph", failure);
        }
    }

    /** Preflight with the actual request header and a hard allocation limit before sending. */
    public byte[] encodeForTransfer(RegistryAccess registries, ConnectionType connectionType) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(256, MAX_BYTES), registries, connectionType);
        try {
            STREAM_CODEC.encode(buffer, this);
            var data = new byte[buffer.readableBytes()];
            buffer.readBytes(data);
            return data;
        } finally {
            buffer.release();
        }
    }

    /** Slices the unchanged graph message, including keys larger than an individual part. */
    public record Part(int containerId, int request, int totalBytes, int offset, byte[] data)
            implements CustomPacketPayload {
        public static final Type<Part> TYPE = new Type<>(AppliedEnhancements.id("plan_graph_part"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Part> STREAM_CODEC =
                StreamCodec.of(Part::encode, Part::decode);

        public Part {
            Objects.requireNonNull(data, "data");
            if (containerId < 0 || request <= 0 || totalBytes <= MAX_DIRECT_BYTES || totalBytes > MAX_BYTES
                    || offset < 0 || offset >= totalBytes || offset % PART_BYTES != 0
                    || data.length != Math.min(PART_BYTES, totalBytes - offset)) {
                throw new IllegalArgumentException("Invalid plan graph part");
            }
        }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }

        private static void encode(RegistryFriendlyByteBuf buffer, Part part) {
            buffer.writeVarInt(part.containerId);
            buffer.writeVarInt(part.request);
            buffer.writeVarInt(part.totalBytes);
            buffer.writeVarInt(part.offset);
            buffer.writeByteArray(part.data);
        }

        private static Part decode(RegistryFriendlyByteBuf buffer) {
            if (buffer.readableBytes() > PART_BYTES + 25) throw new DecoderException("Graph part exceeds budget");
            try {
                return new Part(buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(),
                        buffer.readVarInt(), buffer.readByteArray(PART_BYTES));
            } catch (IllegalArgumentException | NullPointerException | IndexOutOfBoundsException failure) {
                throw new DecoderException("Invalid plan graph part", failure);
            }
        }

        public static void handle(Part part, IPayloadContext context) {
            context.enqueueWork(() -> {
                var menu = context.player().containerMenu;
                if (menu.containerId != part.containerId || !(menu instanceof AelisPlanGraphMenuBridge bridge)) return;
                var data = bridge.appliedenhancements$acceptPlanGraphPart(part);
                if (data == null) return;
                var buffer = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(data),
                        context.player().registryAccess(), context.listener().getConnectionType());
                try {
                    var packet = AelisPlanGraphPayload.STREAM_CODEC.decode(buffer);
                    if (buffer.isReadable() || packet.containerId != part.containerId || packet.request != part.request) {
                        throw new DecoderException("Mismatched plan graph transfer");
                    }
                    bridge.appliedenhancements$acceptPlanGraph(packet.request, packet.graph);
                } finally {
                    buffer.release();
                }
            });
        }
    }

    /** One bounded, ordered response owned by the requesting menu and its current plan. */
    public static final class Assembly {
        private final int containerId;
        private final int request;
        private final byte[] data;
        private int offset;

        public Assembly(Part first) {
            if (first.offset != 0) throw new DecoderException("Missing first graph part");
            containerId = first.containerId;
            request = first.request;
            data = new byte[first.totalBytes];
        }

        public byte[] append(Part part) {
            if (part.containerId != containerId || part.request != request
                    || part.totalBytes != data.length || part.offset != offset) {
                throw new DecoderException("Out of order plan graph part");
            }
            System.arraycopy(part.data, 0, data, offset, part.data.length);
            offset += part.data.length;
            return offset == data.length ? data : null;
        }
    }

    public static void handle(AelisPlanGraphPayload packet, IPayloadContext context) {
        context.enqueueWork(() -> {
            var menu = context.player().containerMenu;
            if (menu.containerId == packet.containerId && menu instanceof AelisPlanGraphMenuBridge bridge) {
                bridge.appliedenhancements$acceptPlanGraph(packet.request, packet.graph);
            }
        });
    }
}
