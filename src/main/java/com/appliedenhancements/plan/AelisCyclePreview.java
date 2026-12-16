package com.appliedenhancements.plan;

import appeng.api.stacks.AEKey;
import com.appliedenhancements.api.AelisCycleSeedPolicy;
import java.math.BigInteger;
import java.util.List;
import java.util.Objects;

/**
 * Bounded, client-safe execution snapshot of an AELIS cyclic crafting phase for Proposal 1
 * (orbital reaction ring + interactive step scrubber + conservation ledger).
 */
public record AelisCyclePreview(
        List<AEKey> keys,
        List<SeedEntry> seeds,
        List<ExternalEntry> externals,
        List<StepEntry> steps,
        List<RingNode> ringNodes,
        List<LedgerRow> ledger,
        AelisCycleSeedPolicy seedPolicy,
        BigInteger totalFirings,
        boolean complete,
        boolean folded) {

    public static final int MAX_KEYS = 512;
    public static final int MAX_STEPS = 12;
    public static final int MAX_RING_NODES = 8;
    public static final AelisCyclePreview EMPTY = new AelisCyclePreview(
            List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
            AelisCycleSeedPolicy.PRESERVE_MINIMUM, BigInteger.ZERO, true, false);

    public record KeyAmount(int keyIndex, BigInteger amount) {
        public KeyAmount {
            Objects.requireNonNull(amount, "amount");
            if (keyIndex < 0 || amount.signum() < 0) {
                throw new IllegalArgumentException("Invalid key amount");
            }
        }
    }

    public record StockDelta(int keyIndex, BigInteger before, BigInteger after) {
        public StockDelta {
            Objects.requireNonNull(before, "before");
            Objects.requireNonNull(after, "after");
            if (keyIndex < 0) throw new IllegalArgumentException("Invalid keyIndex");
        }

        public BigInteger delta() {
            return after.subtract(before);
        }
    }

    public record SeedEntry(int keyIndex, BigInteger required, BigInteger available, BigInteger shortfall) {
        public SeedEntry {
            Objects.requireNonNull(required, "required");
            Objects.requireNonNull(available, "available");
            Objects.requireNonNull(shortfall, "shortfall");
            if (keyIndex < 0) throw new IllegalArgumentException("Invalid seed keyIndex");
        }
    }

    public record ExternalEntry(int keyIndex, BigInteger amount, int firstStepIndex) {
        public ExternalEntry {
            Objects.requireNonNull(amount, "amount");
            if (keyIndex < 0 || amount.signum() < 0) {
                throw new IllegalArgumentException("Invalid external entry");
            }
        }
    }

    public record StepEntry(
            int primaryOutputKey,
            int primaryInputKey,
            BigInteger crafts,
            List<KeyAmount> cycleInputs,
            List<KeyAmount> externalInputs,
            List<KeyAmount> outputs,
            List<StockDelta> afterStock,
            boolean merged) {
        public StepEntry {
            Objects.requireNonNull(crafts, "crafts");
            cycleInputs = List.copyOf(Objects.requireNonNull(cycleInputs, "cycleInputs"));
            externalInputs = List.copyOf(Objects.requireNonNull(externalInputs, "externalInputs"));
            outputs = List.copyOf(Objects.requireNonNull(outputs, "outputs"));
            afterStock = List.copyOf(Objects.requireNonNull(afterStock, "afterStock"));
            if (crafts.signum() <= 0) throw new IllegalArgumentException("Step crafts must be positive");
        }
    }

    public record RingNode(int keyIndex, boolean seed, boolean target, boolean selfReplenishing) {
        public RingNode {
            if (keyIndex < 0) throw new IllegalArgumentException("Invalid ring node keyIndex");
        }
    }

    public record LedgerRow(
            int keyIndex,
            BigInteger seed,
            BigInteger produced,
            BigInteger consumed,
            BigInteger delivered,
            BigInteger retained,
            boolean isSeed,
            boolean isExternal,
            boolean isTarget) {
        public LedgerRow {
            Objects.requireNonNull(seed, "seed");
            Objects.requireNonNull(produced, "produced");
            Objects.requireNonNull(consumed, "consumed");
            Objects.requireNonNull(delivered, "delivered");
            Objects.requireNonNull(retained, "retained");
            if (keyIndex < 0) throw new IllegalArgumentException("Invalid ledger keyIndex");
        }
    }

    public AelisCyclePreview {
        keys = List.copyOf(Objects.requireNonNull(keys, "keys"));
        seeds = List.copyOf(Objects.requireNonNull(seeds, "seeds"));
        externals = List.copyOf(Objects.requireNonNull(externals, "externals"));
        steps = List.copyOf(Objects.requireNonNull(steps, "steps"));
        ringNodes = List.copyOf(Objects.requireNonNull(ringNodes, "ringNodes"));
        ledger = List.copyOf(Objects.requireNonNull(ledger, "ledger"));
        Objects.requireNonNull(seedPolicy, "seedPolicy");
        Objects.requireNonNull(totalFirings, "totalFirings");
        if (keys.size() > MAX_KEYS) {
            throw new IllegalArgumentException("Cycle preview key count exceeds bound");
        }
        int n = keys.size();
        for (var s : seeds) checkIndex(s.keyIndex(), n);
        for (var e : externals) checkIndex(e.keyIndex(), n);
        for (var r : ringNodes) checkIndex(r.keyIndex(), n);
        for (var l : ledger) checkIndex(l.keyIndex(), n);
        for (var st : steps) {
            if (st.primaryOutputKey() >= n || st.primaryInputKey() >= n) {
                throw new IllegalArgumentException("Step primary key out of bounds");
            }
            for (var ka : st.cycleInputs()) checkIndex(ka.keyIndex(), n);
            for (var ka : st.externalInputs()) checkIndex(ka.keyIndex(), n);
            for (var ka : st.outputs()) checkIndex(ka.keyIndex(), n);
            for (var sd : st.afterStock()) checkIndex(sd.keyIndex(), n);
        }
    }

    public boolean isEmpty() {
        return keys.isEmpty() || (steps.isEmpty() && ringNodes.isEmpty() && seeds.isEmpty());
    }

    private static void checkIndex(int idx, int size) {
        if (idx < 0 || idx >= size) throw new IllegalArgumentException("Key index out of bounds: " + idx);
    }
}
