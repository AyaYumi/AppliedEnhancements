package com.github.appliedenhancements.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.appliedenhancements.test.TestAEKey;
import com.github.appliedenhancements.integration.ae2.AelisCalculationPath;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CraftingCalculationPathPayloadTest {
    @ParameterizedTest
    @ValueSource(ints = {256, 257, 301, 1001})
    void finalOutputRoundTripsWithoutLosingDigits(int digits) {
        var amount = BigInteger.TEN.pow(digits - 1).add(BigInteger.ONE);
        var payload = new CraftingCalculationPathPayload(7, AelisCalculationPath.AELIS,
                Map.of(), Map.of(), Map.of(), Map.of(), BigInteger.valueOf(128), amount);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        try {
            var codec = CraftingCalculationPathPayload.STREAM_CODEC;
            codec.encode(buffer, payload);
            assertEquals(payload, codec.decode(buffer));
            assertEquals(0, buffer.readableBytes());
        } finally {
            buffer.release();
        }
    }

    private static final BigInteger HUGE = BigInteger.ONE.shiftLeft(ExactAmountBudget.MAX_VALUE_BYTES * 8 - 2);
    private static final int FULL_COUNT = ExactAmountBudget.MAX_TOTAL_BYTES / ExactAmountBudget.MAX_VALUE_BYTES;

    private static Map<appeng.api.stacks.AEKey, BigInteger> amounts(int count) {
        var entries = new LinkedHashMap<appeng.api.stacks.AEKey, BigInteger>();
        for (int index = 0; index < count; index++) entries.put(new TestAEKey("level_" + index), HUGE);
        return entries;
    }

    @Test void finalOutputSharesTheBudgetWithStorageAndExactAmounts() {
        var entries = amounts(FULL_COUNT - 1);
        assertEquals(HUGE, new CraftingCalculationPathPayload(7, AelisCalculationPath.AELIS,
                Map.of(), entries, Map.of(), Map.of(), null, HUGE).finalOutputAmount());
        assertThrows(IllegalArgumentException.class, () -> new CraftingCalculationPathPayload(7,
                AelisCalculationPath.AELIS, Map.of(), entries, Map.of(), Map.of(), HUGE, BigInteger.ONE));
        assertThrows(IllegalArgumentException.class, () -> new CraftingCalculationPathPayload(7,
                AelisCalculationPath.AELIS, Map.of(), Map.of(), Map.of(), Map.of(), null, HUGE.shiftLeft(1)));
        assertThrows(IllegalArgumentException.class, () -> new CraftingCalculationPathPayload(7,
                AelisCalculationPath.AELIS, Map.of(), Map.of(), Map.of(), Map.of(), null, BigInteger.ONE.negate()));
    }

    @Test void emptyFinalOutputEncodingIsRejected() {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.NEOFORGE);
        try {
            buffer.writeVarInt(7);
            buffer.writeByte(AelisCalculationPath.AELIS.networkId());
            for (int count = 0; count < 4; count++) buffer.writeVarInt(0);
            buffer.writeBoolean(false);
            buffer.writeBoolean(true);
            buffer.writeByteArray(new byte[0]);
            buffer.writeVarInt(0);
            assertThrows(DecoderException.class, () -> CraftingCalculationPathPayload.STREAM_CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test void exactCyclicAmountsAreImmutableAndShareTheOtherExactFieldsBudget() {
        var key = new TestAEKey("cyclic_output");
        var cyclic = new BigInteger("44444444444444444444448");
        var source = new LinkedHashMap<appeng.api.stacks.AEKey, BigInteger>();
        source.put(key, cyclic);
        var payload = new CraftingCalculationPathPayload(7, AelisCalculationPath.AELIS,
                Map.of(key, Long.MAX_VALUE), Map.of(key, cyclic.multiply(BigInteger.TWO)),
                Map.of(), Map.of(), null, null, source);
        source.clear();
        assertEquals(cyclic, payload.bigIntegerCyclicCraftAmounts().get(key));
        assertThrows(UnsupportedOperationException.class, () -> payload.bigIntegerCyclicCraftAmounts().clear());
        assertThrows(IllegalArgumentException.class, () -> new CraftingCalculationPathPayload(7,
                AelisCalculationPath.AELIS, Map.of(), Map.of(), Map.of(), Map.of(), null, null,
                Map.of(key, BigInteger.ZERO)));
        var half = amounts(FULL_COUNT / 2);
        assertThrows(IllegalArgumentException.class, () -> new CraftingCalculationPathPayload(7,
                AelisCalculationPath.AELIS, Map.of(), half, Map.of(), half, null, null, Map.of(key, BigInteger.ONE)));
    }

    @Test void exactBytesRetainPrecisionAndShareThePayloadBudget() {
        var bytes = BigInteger.TEN.pow(24).add(BigInteger.ONE);
        assertEquals(bytes, new CraftingCalculationPathPayload(7, AelisCalculationPath.AELIS,
                Map.of(), Map.of(), Map.of(), Map.of(), bytes).bigIntegerBytes());
        assertThrows(IllegalArgumentException.class, () -> new CraftingCalculationPathPayload(7,
                AelisCalculationPath.AELIS, Map.of(), Map.of(), Map.of(), Map.of(), BigInteger.ONE.negate()));
        var entries = amounts(FULL_COUNT / 2);
        assertThrows(IllegalArgumentException.class, () -> new CraftingCalculationPathPayload(7,
                AelisCalculationPath.AELIS, Map.of(), entries, entries, Map.of(), BigInteger.ONE));
    }

    @Test void storedAmountsAreExactImmutableAndShareAllThreeBudgets() {
        var key = new TestAEKey("infinite_essence");
        var source = new LinkedHashMap<appeng.api.stacks.AEKey, BigInteger>();
        var amount = new BigInteger("9216000000000000000000");
        source.put(key, amount);
        var payload = new CraftingCalculationPathPayload(7, AelisCalculationPath.AELIS,
                Map.of(), Map.of(), Map.of(), source);
        source.clear();
        assertEquals(amount, payload.bigIntegerStoredAmounts().get(key));
        assertThrows(UnsupportedOperationException.class, () -> payload.bigIntegerStoredAmounts().clear());
        assertThrows(IllegalArgumentException.class, () -> new CraftingCalculationPathPayload(
                7, AelisCalculationPath.AELIS, Map.of(), Map.of(), Map.of(), Map.of(key, BigInteger.ZERO)));
        var half = amounts(FULL_COUNT / 2);
        assertThrows(IllegalArgumentException.class, () -> new CraftingCalculationPathPayload(
                7, AelisCalculationPath.AELIS, Map.of(), half, half, Map.of(key, BigInteger.ONE)));
    }
    @Test
    void cyclicCraftAmountsArePositiveAndDefensivelyCopied() {
        var redstone = new TestAEKey("redstone");
        var source = new LinkedHashMap<appeng.api.stacks.AEKey, Long>();
        source.put(redstone, 42L);

        var payload = new CraftingCalculationPathPayload(
                7, AelisCalculationPath.AELIS, source,
                Map.of(redstone, BigInteger.TEN.pow(21)));
        source.clear();

        assertEquals(Map.of(redstone, 42L), payload.cyclicCraftAmounts());
        assertThrows(UnsupportedOperationException.class,
                () -> payload.cyclicCraftAmounts().clear());
        assertEquals(BigInteger.TEN.pow(21),
                payload.bigIntegerCraftAmounts().get(redstone));
        assertThrows(IllegalArgumentException.class,
                () -> new CraftingCalculationPathPayload(
                        7, AelisCalculationPath.AELIS,
                        Map.of(redstone, 0L), Map.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new CraftingCalculationPathPayload(
                        7, AelisCalculationPath.AELIS,
                        Map.of(), Map.of(redstone,
                                BigInteger.ONE.shiftLeft(65_536 * 8))));
    }

    @Test void missingAmountsAreExactImmutableAndShareThePayloadBudget() {
        var key = new TestAEKey("raw_essence");
        var source = new LinkedHashMap<appeng.api.stacks.AEKey, BigInteger>();
        source.put(key, BigInteger.TEN.pow(21));
        var payload = new CraftingCalculationPathPayload(7, AelisCalculationPath.AELIS, Map.of(), Map.of(), source);
        source.clear();
        assertEquals(BigInteger.TEN.pow(21), payload.bigIntegerMissingAmounts().get(key));
        assertThrows(UnsupportedOperationException.class, () -> payload.bigIntegerMissingAmounts().clear());
        assertThrows(IllegalArgumentException.class, () -> new CraftingCalculationPathPayload(
                7, AelisCalculationPath.AELIS, Map.of(), Map.of(), Map.of(key, BigInteger.valueOf(-1))));
    }
}
