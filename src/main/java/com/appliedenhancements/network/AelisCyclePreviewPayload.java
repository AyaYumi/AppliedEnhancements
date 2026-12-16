package com.appliedenhancements.network;

import appeng.api.stacks.AEKey;
import com.appliedenhancements.AppliedEnhancements;
import com.appliedenhancements.ae2.AelisPlanGraphMenuBridge;
import com.appliedenhancements.api.AelisCycleSeedPolicy;
import com.appliedenhancements.plan.AelisCyclePreview;
import com.appliedenhancements.plan.AelisCyclePreview.ExternalEntry;
import com.appliedenhancements.plan.AelisCyclePreview.KeyAmount;
import com.appliedenhancements.plan.AelisCyclePreview.LedgerRow;
import com.appliedenhancements.plan.AelisCyclePreview.RingNode;
import com.appliedenhancements.plan.AelisCyclePreview.SeedEntry;
import com.appliedenhancements.plan.AelisCyclePreview.StepEntry;
import com.appliedenhancements.plan.AelisCyclePreview.StockDelta;
import io.netty.handler.codec.DecoderException;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Optional payload carrying the bounded cyclic execution snapshot alongside the plan graph. */
public record AelisCyclePreviewPayload(int containerId, int request, AelisCyclePreview preview)
        implements CustomPacketPayload {
    private static final int MAX_BYTES = 524_288;
    private static final int MAX_BIGINT_BYTES = 4096;
    private static final int MAX_LIST = 2048;

    public static final Type<AelisCyclePreviewPayload> TYPE =
            new Type<>(AppliedEnhancements.id("plan_cycle_preview"));
    public static final StreamCodec<RegistryFriendlyByteBuf, AelisCyclePreviewPayload> STREAM_CODEC =
            StreamCodec.of(AelisCyclePreviewPayload::encode, AelisCyclePreviewPayload::decode);

    public AelisCyclePreviewPayload {
        if (containerId < 0 || request <= 0) throw new IllegalArgumentException("Invalid cycle preview response");
        Objects.requireNonNull(preview, "preview");
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    private static void encode(RegistryFriendlyByteBuf buf, AelisCyclePreviewPayload packet) {
        int start = buf.writerIndex();
        buf.writeVarInt(packet.containerId);
        buf.writeVarInt(packet.request);
        var p = packet.preview;
        buf.writeBoolean(p.complete());
        buf.writeBoolean(p.folded());
        buf.writeEnum(p.seedPolicy());
        writeBigInt(buf, p.totalFirings());

        buf.writeVarInt(p.keys().size());
        for (var key : p.keys()) AEKey.writeKey(buf, key);

        buf.writeVarInt(p.seeds().size());
        for (var s : p.seeds()) {
            buf.writeVarInt(s.keyIndex());
            writeBigInt(buf, s.required());
            writeBigInt(buf, s.available());
            writeBigInt(buf, s.shortfall());
        }

        buf.writeVarInt(p.externals().size());
        for (var e : p.externals()) {
            buf.writeVarInt(e.keyIndex());
            writeBigInt(buf, e.amount());
            buf.writeVarInt(e.firstStepIndex());
        }

        buf.writeVarInt(p.steps().size());
        for (var st : p.steps()) {
            buf.writeVarInt(st.primaryOutputKey() + 1);
            buf.writeVarInt(st.primaryInputKey() + 1);
            writeBigInt(buf, st.crafts());
            buf.writeBoolean(st.merged());
            writeKeyAmounts(buf, st.cycleInputs());
            writeKeyAmounts(buf, st.externalInputs());
            writeKeyAmounts(buf, st.outputs());
            buf.writeVarInt(st.afterStock().size());
            for (var sd : st.afterStock()) {
                buf.writeVarInt(sd.keyIndex());
                writeBigInt(buf, sd.before());
                writeBigInt(buf, sd.after());
            }
        }

        buf.writeVarInt(p.ringNodes().size());
        for (var rn : p.ringNodes()) {
            buf.writeVarInt(rn.keyIndex());
            buf.writeBoolean(rn.seed());
            buf.writeBoolean(rn.target());
            buf.writeBoolean(rn.selfReplenishing());
        }

        buf.writeVarInt(p.ledger().size());
        for (var lr : p.ledger()) {
            buf.writeVarInt(lr.keyIndex());
            writeBigInt(buf, lr.seed());
            writeBigInt(buf, lr.produced());
            writeBigInt(buf, lr.consumed());
            writeBigInt(buf, lr.delivered());
            writeBigInt(buf, lr.retained());
            buf.writeBoolean(lr.isSeed());
            buf.writeBoolean(lr.isExternal());
            buf.writeBoolean(lr.isTarget());
        }
        if (buf.writerIndex() - start > MAX_BYTES) {
            throw new IllegalArgumentException("Cycle preview exceeds packet budget");
        }
    }

    private static AelisCyclePreviewPayload decode(RegistryFriendlyByteBuf buf) {
        if (buf.readableBytes() > MAX_BYTES) throw new DecoderException("Cycle preview exceeds packet budget");
        try {
            int containerId = buf.readVarInt();
            int request = buf.readVarInt();
            boolean complete = buf.readBoolean();
            boolean folded = buf.readBoolean();
            var policy = buf.readEnum(AelisCycleSeedPolicy.class);
            var totalFirings = readBigInt(buf);

            int keyCount = readCount(buf, AelisCyclePreview.MAX_KEYS);
            var keys = new ArrayList<AEKey>(keyCount);
            for (int i = 0; i < keyCount; i++) keys.add(Objects.requireNonNull(AEKey.readKey(buf)));

            int seedCount = readCount(buf, MAX_LIST);
            var seeds = new ArrayList<SeedEntry>(seedCount);
            for (int i = 0; i < seedCount; i++) {
                seeds.add(new SeedEntry(buf.readVarInt(), readBigInt(buf), readBigInt(buf), readBigInt(buf)));
            }

            int extCount = readCount(buf, MAX_LIST);
            var externals = new ArrayList<ExternalEntry>(extCount);
            for (int i = 0; i < extCount; i++) {
                externals.add(new ExternalEntry(buf.readVarInt(), readBigInt(buf), buf.readVarInt()));
            }

            int stepCount = readCount(buf, AelisCyclePreview.MAX_STEPS);
            var steps = new ArrayList<StepEntry>(stepCount);
            for (int i = 0; i < stepCount; i++) {
                int pOut = buf.readVarInt() - 1;
                int pIn = buf.readVarInt() - 1;
                var crafts = readBigInt(buf);
                boolean merged = buf.readBoolean();
                var cIn = readKeyAmounts(buf);
                var eIn = readKeyAmounts(buf);
                var out = readKeyAmounts(buf);
                int sdCount = readCount(buf, MAX_LIST);
                var sds = new ArrayList<StockDelta>(sdCount);
                for (int j = 0; j < sdCount; j++) {
                    sds.add(new StockDelta(buf.readVarInt(), readBigInt(buf), readBigInt(buf)));
                }
                steps.add(new StepEntry(pOut, pIn, crafts, cIn, eIn, out, sds, merged));
            }

            int ringCount = readCount(buf, AelisCyclePreview.MAX_RING_NODES);
            var ringNodes = new ArrayList<RingNode>(ringCount);
            for (int i = 0; i < ringCount; i++) {
                ringNodes.add(new RingNode(buf.readVarInt(), buf.readBoolean(), buf.readBoolean(), buf.readBoolean()));
            }

            int ledgerCount = readCount(buf, MAX_LIST);
            var ledger = new ArrayList<LedgerRow>(ledgerCount);
            for (int i = 0; i < ledgerCount; i++) {
                ledger.add(new LedgerRow(buf.readVarInt(), readBigInt(buf), readBigInt(buf), readBigInt(buf),
                        readBigInt(buf), readBigInt(buf), buf.readBoolean(), buf.readBoolean(), buf.readBoolean()));
            }

            return new AelisCyclePreviewPayload(containerId, request, new AelisCyclePreview(
                    keys, seeds, externals, steps, ringNodes, ledger, policy, totalFirings, complete, folded));
        } catch (IllegalArgumentException | NullPointerException | IndexOutOfBoundsException failure) {
            throw new DecoderException("Invalid cycle preview payload", failure);
        }
    }

    private static void writeKeyAmounts(RegistryFriendlyByteBuf buf, List<KeyAmount> items) {
        buf.writeVarInt(items.size());
        for (var ka : items) {
            buf.writeVarInt(ka.keyIndex());
            writeBigInt(buf, ka.amount());
        }
    }

    private static List<KeyAmount> readKeyAmounts(RegistryFriendlyByteBuf buf) {
        int count = readCount(buf, MAX_LIST);
        var list = new ArrayList<KeyAmount>(count);
        for (int i = 0; i < count; i++) list.add(new KeyAmount(buf.readVarInt(), readBigInt(buf)));
        return list;
    }

    private static int readCount(RegistryFriendlyByteBuf buf, int max) {
        int count = buf.readVarInt();
        if (count < 0 || count > max) throw new DecoderException("Invalid cycle preview count: " + count);
        return count;
    }

    private static void writeBigInt(RegistryFriendlyByteBuf buf, BigInteger value) {
        byte[] bytes = value.toByteArray();
        if (bytes.length > MAX_BIGINT_BYTES) throw new IllegalArgumentException("BigInteger too large");
        buf.writeByteArray(bytes);
    }

    private static BigInteger readBigInt(RegistryFriendlyByteBuf buf) {
        byte[] bytes = buf.readByteArray(MAX_BIGINT_BYTES);
        if (bytes.length == 0) throw new DecoderException("Empty BigInteger");
        return new BigInteger(bytes);
    }

    public static void handle(AelisCyclePreviewPayload packet, IPayloadContext context) {
        context.enqueueWork(() -> {
            var menu = context.player().containerMenu;
            if (menu.containerId == packet.containerId && menu instanceof AelisPlanGraphMenuBridge bridge) {
                bridge.appliedenhancements$acceptCyclePreview(packet.request, packet.preview);
            }
        });
    }
}
