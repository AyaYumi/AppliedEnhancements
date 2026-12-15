package com.github.appliedenhancements.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import java.math.BigInteger;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

class ExactAmountBudgetTest {
    @Test void statusAmountsRoundTripToTheSharedLimit() {
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        var writer = new ExactAmountBudget();
        var reader = new ExactAmountBudget();
        var amount = BigInteger.ONE.shiftLeft(65_536 * 8 - 1).subtract(BigInteger.ONE);
        try {
            for (int index = 0; index < 128; index++) {
                writer.write(buffer, amount);
                assertEquals(amount, reader.read(buffer));
                assertEquals(0, buffer.readableBytes());
                buffer.clear();
            }
            assertThrows(IllegalArgumentException.class, () -> writer.write(buffer, BigInteger.ONE));
            assertEquals(0, buffer.readableBytes());
            buffer.writeByteArray(new byte[] {1});
            assertThrows(DecoderException.class, () -> reader.read(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test void invalidValuesAreRejectedBeforeUse() {
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var budget = new ExactAmountBudget();
            buffer.writeByteArray(new byte[] {-1});
            assertThrows(DecoderException.class, () -> budget.read(buffer));
            buffer.writeByteArray(new byte[65_537]);
            assertThrows(DecoderException.class, () -> budget.read(buffer));
            buffer.clear();
            buffer.writeVarInt(10);
            assertThrows(DecoderException.class, () -> budget.read(buffer));
        } finally {
            buffer.release();
        }
    }
}
