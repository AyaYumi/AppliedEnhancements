package com.github.appliedenhancements.network;

import io.netty.handler.codec.DecoderException;
import java.math.BigInteger;
import net.minecraft.network.FriendlyByteBuf;

public final class ExactAmountBudget {
    static final int MAX_VALUE_BYTES = 64 * 1024;
    static final int MAX_TOTAL_BYTES = 8 * 1024 * 1024;
    private int remaining = MAX_TOTAL_BYTES;

    public void account(BigInteger value) {
        if (value.signum() < 0) throw new IllegalArgumentException("Negative exact crafting amount");
        int bytes = value.bitLength() / Byte.SIZE + 1;
        if (bytes > MAX_VALUE_BYTES) {
            throw new IllegalArgumentException("Exact crafting amount requires " + bytes + " bytes, limit " + MAX_VALUE_BYTES);
        }
        if (bytes > remaining) {
            throw new IllegalArgumentException("Exact crafting amounts exceed " + MAX_TOTAL_BYTES
                    + " bytes in one snapshot (need " + bytes + ", remaining " + remaining + ")");
        }
        remaining -= bytes;
    }

    public void write(FriendlyByteBuf buffer, BigInteger value) {
        account(value);
        buffer.writeByteArray(value.toByteArray());
    }

    public BigInteger read(FriendlyByteBuf buffer) {
        int length = buffer.readVarInt();
        if (length <= 0 || length > MAX_VALUE_BYTES || length > remaining || length > buffer.readableBytes()) {
            throw new DecoderException("Invalid exact crafting amount length " + length + " (remaining " + remaining + ")");
        }
        remaining -= length;
        byte[] bytes = new byte[length];
        buffer.readBytes(bytes);
        var value = new BigInteger(bytes);
        if (value.signum() < 0) throw new DecoderException("Negative exact crafting amount");
        return value;
    }
}
