package com.appliedenhancements.devices;

import appeng.menu.guisync.PacketWritable;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.item.component.CustomData;

public record TransferSettings(int inputProbe, int inputWork, int outputProbe, int outputWork,
        int inputs, long transferLimit) implements PacketWritable {
    public static final TransferSettings DEFAULT = new TransferSettings(20, 1, 20, 1, 0, Long.MAX_VALUE);
    private static final String KEY = "appliedenhancements:transfer_settings";

    public enum Field { INPUT_PROBE, INPUT_WORK, OUTPUT_PROBE, OUTPUT_WORK, FACE, AMOUNT }
    public record Edit(Field field, long value, int face) {}

    public TransferSettings(RegistryFriendlyByteBuf buf) {
        this(buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                buf.readUnsignedByte(), buf.readVarLong());
    }

    @Override
    public void writeToPacket(RegistryFriendlyByteBuf buf) {
        buf.writeVarInt(inputProbe).writeVarInt(inputWork).writeVarInt(outputProbe).writeVarInt(outputWork);
        buf.writeByte(inputs);
        buf.writeVarLong(transferLimit);
    }

    public record FaceEdit(int face, boolean enabled) {
        public int apply(int mask) {
            if (face < 0 || face >= 6) return mask;
            int bit = 1 << face;
            return enabled ? mask | bit : mask & ~bit;
        }
    }

    public TransferSettings with(Edit edit, Kind kind) {
        if (edit == null || edit.field == null) return this;
        long value = edit.value;
        if (edit.field != Field.AMOUNT && value > Integer.MAX_VALUE) return this;
        int ip = inputProbe, iw = inputWork, op = outputProbe, ow = outputWork;
        int in = inputs;
        long limit = transferLimit;
        switch (edit.field) {
            case AMOUNT -> { if (kind != Kind.INTERFACE && value > 0) limit = value; }
            case INPUT_PROBE -> { if (kind != Kind.EXPORT && value > 0) ip = (int) value; }
            case INPUT_WORK -> { if (kind != Kind.EXPORT && value > 0) iw = (int) value; }
            case OUTPUT_PROBE -> { if (kind != Kind.IMPORT && value > 0) op = (int) value; }
            case OUTPUT_WORK -> { if (kind != Kind.IMPORT && value > 0) ow = (int) value; }
            case FACE -> {
                if (kind == Kind.INTERFACE && (value == 0 || value == 1)) in = new FaceEdit(edit.face, value == 1).apply(in);
            }
        }
        return new TransferSettings(ip, iw, op, ow, in, limit);
    }

    public enum Kind { INTERFACE, IMPORT, EXPORT }

    public void write(CompoundTag parent) {
        if (equals(DEFAULT)) {
            parent.remove(KEY);
            return;
        }
        var tag = new CompoundTag();
        tag.putInt("inputProbe", inputProbe);
        tag.putInt("inputWork", inputWork);
        tag.putInt("outputProbe", outputProbe);
        tag.putInt("outputWork", outputWork);
        tag.putInt("inputs", inputs);
        if (transferLimit != Long.MAX_VALUE) tag.putLong("transferLimit", transferLimit);
        parent.put(KEY, tag);
    }

    public static TransferSettings read(CompoundTag parent) {
        var tag = parent.getCompound(KEY);
        int inputs = tag.getInt("inputs") & 63;
        if (tag.contains("extract") && !tag.getBoolean("extract")) inputs = 0;
        long limit = tag.getLong("transferLimit");
        return new TransferSettings(interval(tag, "inputProbe", 20), interval(tag, "inputWork", 1),
                interval(tag, "outputProbe", 20), interval(tag, "outputWork", 1),
                inputs, limit > 0 ? limit : Long.MAX_VALUE);
    }

    public static int legacyEjectFaces(CompoundTag parent) {
        var tag = parent.getCompound(KEY);
        return tag.getBoolean("eject") ? tag.getInt("outputs") & 63 : 0;
    }

    private static int interval(CompoundTag tag, String key, int fallback) {
        int ticks = tag.getInt(key);
        return ticks > 0 ? ticks : fallback;
    }

    public void pack(DataComponentMap.Builder builder) {
        if (equals(DEFAULT)) return;
        var tag = builder.build().getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        write(tag);
        builder.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
    }

    public static TransferSettings unpack(DataComponentMap data) {
        return read(data.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag());
    }
}
