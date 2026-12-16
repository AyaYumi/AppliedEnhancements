package com.appliedenhancements.runtime;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.stacks.AEKey;
import com.appliedenhancements.api.AelisCycleExecutionApi;
import com.appliedenhancements.api.AelisCycleExecutionPlan;
import com.appliedenhancements.api.AelisCycleSeedPolicy;
import com.appliedenhancements.api.AelisExactCraftingPlanApi;
import com.appliedenhancements.plan.AelisCyclePreview;
import com.appliedenhancements.plan.AelisCyclePreview.ExternalEntry;
import com.appliedenhancements.plan.AelisCyclePreview.KeyAmount;
import com.appliedenhancements.plan.AelisCyclePreview.LedgerRow;
import com.appliedenhancements.plan.AelisCyclePreview.RingNode;
import com.appliedenhancements.plan.AelisCyclePreview.SeedEntry;
import com.appliedenhancements.plan.AelisCyclePreview.StepEntry;
import com.appliedenhancements.plan.AelisCyclePreview.StockDelta;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Projects an existing {@link ICraftingPlan} and its attached {@link AelisCycleExecutionPlan} into
 * a bounded {@link AelisCyclePreview} without mutating or re-running the planner.
 */
public final class AelisCyclePreviewBuilder {
    private static final int DISPLAY_STEP_CAP = 8;

    private final LinkedHashMap<AEKey, Integer> keyIds = new LinkedHashMap<>();

    private AelisCyclePreviewBuilder() {}

    public static AelisCyclePreview build(ICraftingPlan plan) {
        if (plan == null) return AelisCyclePreview.EMPTY;
        var cycleOpt = AelisCycleExecutionApi.getPlan(plan);
        if (cycleOpt.isEmpty()) {
            return buildFallbackFromAmounts(plan);
        }
        return new AelisCyclePreviewBuilder().buildFromExecutionPlan(plan, cycleOpt.get());
    }

    private int id(AEKey key) {
        if (key == null) return -1;
        Integer existing = keyIds.get(key);
        if (existing != null) return existing;
        if (keyIds.size() >= AelisCyclePreview.MAX_KEYS) return -1;
        int next = keyIds.size();
        keyIds.put(key, next);
        return next;
    }

    private AelisCyclePreview buildFromExecutionPlan(ICraftingPlan plan, AelisCycleExecutionPlan cycle) {
        var patternTimes = AelisExactCraftingPlanApi.getPatternTimes(plan);
        var patternByDef = new LinkedHashMap<AEKey, IPatternDetails>();
        for (var pattern : patternTimes.keySet()) {
            if (pattern != null && pattern.getDefinition() != null) {
                patternByDef.putIfAbsent(pattern.getDefinition(), pattern);
            }
        }
        var storedAmounts = AelisExactCraftingPlanApi.getStoredAmounts(plan);
        var missingAmounts = new LinkedHashMap<AEKey, BigInteger>();
        plan.missingItems().forEach(entry -> missingAmounts.put(entry.getKey(), BigInteger.valueOf(entry.getLongValue())));
        var finalOutputKey = plan.finalOutput().what();
        var finalOutputAmt = AelisExactCraftingPlanApi.getFinalOutputAmount(plan);

        var protectedKeys = cycle.protectedKeys();
        var cyclePatternDefs = cycle.patternDefinitions();
        var phaseOutputs = cycle.phase() == null ? Map.<AEKey, Map<AEKey, Long>>of()
                : cycle.phase().outputsPerPattern();

        // 1. Parse raw steps: cycle inputs, external inputs, outputs, self-replenishing keys.
        record RawStep(AEKey primaryOut, AEKey primaryIn, BigInteger crafts,
                Map<AEKey, BigInteger> cycleIn, Map<AEKey, BigInteger> extIn, Map<AEKey, BigInteger> out) {}

        var cycleInternalKeys = new LinkedHashSet<AEKey>(protectedKeys);
        cycleInternalKeys.addAll(cycle.minimumSeeds().keySet());
        for (var outMap : phaseOutputs.values()) cycleInternalKeys.addAll(outMap.keySet());

        var rawSteps = new ArrayList<RawStep>(cycle.steps().size());
        var allCycleKeys = new LinkedHashSet<AEKey>(cycle.minimumSeeds().keySet());
        var selfReplenishing = new LinkedHashSet<AEKey>();
        var totalFirings = BigInteger.ZERO;

        var matchedCyclePatterns = new LinkedHashSet<IPatternDetails>();
        for (var step : cycle.steps()) {
            BigInteger crafts = step.exactCrafts();
            totalFirings = totalFirings.add(crafts);
            selfReplenishing.addAll(step.selfReplenishingInputs());

            var cIn = new LinkedHashMap<AEKey, BigInteger>();
            AEKey primaryIn = null;
            for (var e : step.inputsPerCraft().entrySet()) {
                BigInteger total = BigInteger.valueOf(e.getValue()).multiply(crafts);
                cIn.merge(e.getKey(), total, BigInteger::add);
                allCycleKeys.add(e.getKey());
                if (primaryIn == null) primaryIn = e.getKey();
            }

            var eIn = new LinkedHashMap<AEKey, BigInteger>();
            var pattern = patternByDef.get(step.patternDefinition());
            if (pattern == null) {
                pattern = findMatchingPattern(patternTimes.keySet(), step.inputsPerCraft().keySet(),
                        phaseOutputs.get(step.patternDefinition()));
            }
            if (pattern != null) {
                matchedCyclePatterns.add(pattern);
                for (var input : pattern.getInputs()) {
                    var choices = input.getPossibleInputs();
                    if (choices.length == 0 || choices[0] == null || choices[0].amount() <= 0) continue;
                    // Skip inputs already accounted for in protected cycle keys or step cycle inputs.
                    boolean matchesCycle = false;
                    for (var ch : choices) {
                        if (ch != null && (step.inputsPerCraft().containsKey(ch.what())
                                || cycleInternalKeys.contains(ch.what()))) {
                            matchesCycle = true;
                            break;
                        }
                    }
                    if (matchesCycle) continue;
                    AEKey chosenKey = pickExternalKey(choices, storedAmounts, missingAmounts);
                    long perCraft = chosenAmount(choices, chosenKey) * input.getMultiplier();
                    if (chosenKey != null && perCraft > 0) {
                        eIn.merge(chosenKey, BigInteger.valueOf(perCraft).multiply(crafts), BigInteger::add);
                    }
                }
            }

            var out = new LinkedHashMap<AEKey, BigInteger>();
            var knownOut = phaseOutputs.get(step.patternDefinition());
            if (knownOut != null && !knownOut.isEmpty()) {
                for (var e : knownOut.entrySet()) {
                    BigInteger total = BigInteger.valueOf(e.getValue()).multiply(crafts);
                    out.merge(e.getKey(), total, BigInteger::add);
                }
            } else if (pattern != null) {
                for (var stack : pattern.getOutputs()) {
                    if (stack == null || stack.amount() <= 0) continue;
                    BigInteger total = BigInteger.valueOf(stack.amount()).multiply(crafts);
                    out.merge(stack.what(), total, BigInteger::add);
                }
            }

            AEKey primaryOut = null;
            for (var k : out.keySet()) {
                if (protectedKeys.contains(k)) { primaryOut = k; break; }
            }
            if (primaryOut == null && !out.isEmpty()) primaryOut = out.keySet().iterator().next();
            if (primaryOut != null) allCycleKeys.add(primaryOut);
            for (var k : out.keySet()) {
                if (protectedKeys.contains(k) || k.equals(finalOutputKey)) allCycleKeys.add(k);
            }
            if (primaryIn == null && !cIn.isEmpty()) primaryIn = cIn.keySet().iterator().next();
            rawSteps.add(new RawStep(primaryOut, primaryIn, crafts, cIn, eIn, out));
        }

        // 2. Dry-run to compute initial stock floor so every step's stock stays non-negative.
        var initialStock = new LinkedHashMap<AEKey, BigInteger>();
        for (var e : cycle.minimumSeeds().entrySet()) {
            initialStock.put(e.getKey(), BigInteger.valueOf(e.getValue()));
        }
        var sim = new LinkedHashMap<>(initialStock);
        var minSeen = new LinkedHashMap<AEKey, BigInteger>();
        for (var k : allCycleKeys) minSeen.put(k, sim.getOrDefault(k, BigInteger.ZERO));

        for (var rs : rawSteps) {
            for (var e : rs.cycleIn().entrySet()) {
                BigInteger after = sim.getOrDefault(e.getKey(), BigInteger.ZERO).subtract(e.getValue());
                sim.put(e.getKey(), after);
                minSeen.merge(e.getKey(), after, BigInteger::min);
            }
            for (var e : rs.out().entrySet()) {
                sim.merge(e.getKey(), e.getValue(), BigInteger::add);
            }
        }
        for (var e : minSeen.entrySet()) {
            if (e.getValue().signum() < 0) {
                initialStock.merge(e.getKey(), e.getValue().negate(), BigInteger::add);
            }
        }

        // 3. Fold raw steps if there are too many for a clean scrubber bar.
        boolean folded = rawSteps.size() > DISPLAY_STEP_CAP;
        record DisplayStep(AEKey primaryOut, AEKey primaryIn, BigInteger crafts,
                Map<AEKey, BigInteger> cycleIn, Map<AEKey, BigInteger> extIn,
                Map<AEKey, BigInteger> out, boolean merged) {}
        var displaySteps = new ArrayList<DisplayStep>();
        if (!folded) {
            for (var rs : rawSteps) {
                displaySteps.add(new DisplayStep(rs.primaryOut(), rs.primaryIn(), rs.crafts(),
                        rs.cycleIn(), rs.extIn(), rs.out(), false));
            }
        } else {
            // Keep first 3 steps, chunk middle steps into 3 merged buckets, keep last 2 steps (total 8).
            int total = rawSteps.size();
            int head = 3;
            int tail = 2;
            for (int i = 0; i < head; i++) {
                var rs = rawSteps.get(i);
                displaySteps.add(new DisplayStep(rs.primaryOut(), rs.primaryIn(), rs.crafts(),
                        rs.cycleIn(), rs.extIn(), rs.out(), false));
            }
            int midStart = head;
            int midEnd = total - tail;
            int buckets = Math.min(3, midEnd - midStart);
            for (int b = 0; b < buckets; b++) {
                int from = midStart + (midEnd - midStart) * b / buckets;
                int to = midStart + (midEnd - midStart) * (b + 1) / buckets;
                var crafts = BigInteger.ZERO;
                var cIn = new LinkedHashMap<AEKey, BigInteger>();
                var eIn = new LinkedHashMap<AEKey, BigInteger>();
                var out = new LinkedHashMap<AEKey, BigInteger>();
                AEKey pIn = rawSteps.get(from).primaryIn();
                AEKey pOut = rawSteps.get(to - 1).primaryOut();
                for (int i = from; i < to; i++) {
                    var rs = rawSteps.get(i);
                    crafts = crafts.add(rs.crafts());
                    rs.cycleIn().forEach((k, v) -> cIn.merge(k, v, BigInteger::add));
                    rs.extIn().forEach((k, v) -> eIn.merge(k, v, BigInteger::add));
                    rs.out().forEach((k, v) -> out.merge(k, v, BigInteger::add));
                }
                displaySteps.add(new DisplayStep(pOut, pIn, crafts, cIn, eIn, out, to - from > 1));
            }
            for (int i = midEnd; i < total; i++) {
                var rs = rawSteps.get(i);
                displaySteps.add(new DisplayStep(rs.primaryOut(), rs.primaryIn(), rs.crafts(),
                        rs.cycleIn(), rs.extIn(), rs.out(), false));
            }
        }

        // 4. Register keys and build ring nodes (clockwise order: seeds first, then step outputs).
        var ringKeyOrder = new LinkedHashSet<AEKey>();
        for (var k : cycle.minimumSeeds().keySet()) {
            if (ringKeyOrder.size() < AelisCyclePreview.MAX_RING_NODES) ringKeyOrder.add(k);
        }
        for (var ds : displaySteps) {
            if (ds.primaryIn() != null && ringKeyOrder.size() < AelisCyclePreview.MAX_RING_NODES) {
                ringKeyOrder.add(ds.primaryIn());
            }
            if (ds.primaryOut() != null && ringKeyOrder.size() < AelisCyclePreview.MAX_RING_NODES) {
                ringKeyOrder.add(ds.primaryOut());
            }
        }
        for (var k : allCycleKeys) {
            if (ringKeyOrder.size() < AelisCyclePreview.MAX_RING_NODES) ringKeyOrder.add(k);
        }

        // Register all keys upfront so IDs are stable.
        for (var k : ringKeyOrder) id(k);
        for (var k : allCycleKeys) id(k);

        // 5. Compute step-by-step exact stock snapshots and aggregate external inputs / totals.
        var running = new LinkedHashMap<AEKey, BigInteger>();
        for (var k : allCycleKeys) running.put(k, initialStock.getOrDefault(k, BigInteger.ZERO));
        var totalProduced = new LinkedHashMap<AEKey, BigInteger>();
        var totalConsumed = new LinkedHashMap<AEKey, BigInteger>();
        var externalTotals = new LinkedHashMap<AEKey, BigInteger>();
        var externalFirstStep = new LinkedHashMap<AEKey, Integer>();
        var stepEntries = new ArrayList<StepEntry>(displaySteps.size());

        for (int idx = 0; idx < displaySteps.size(); idx++) {
            var ds = displaySteps.get(idx);
            var beforeSnap = new LinkedHashMap<>(running);

            var cInList = new ArrayList<KeyAmount>();
            for (var e : ds.cycleIn().entrySet()) {
                int kid = id(e.getKey());
                if (kid >= 0) cInList.add(new KeyAmount(kid, e.getValue()));
                totalConsumed.merge(e.getKey(), e.getValue(), BigInteger::add);
                running.merge(e.getKey(), e.getValue().negate(), BigInteger::add);
            }
            var eInList = new ArrayList<KeyAmount>();
            for (var e : ds.extIn().entrySet()) {
                int kid = id(e.getKey());
                if (kid >= 0) eInList.add(new KeyAmount(kid, e.getValue()));
                externalTotals.merge(e.getKey(), e.getValue(), BigInteger::add);
                externalFirstStep.putIfAbsent(e.getKey(), idx);
                totalConsumed.merge(e.getKey(), e.getValue(), BigInteger::add);
            }
            var outList = new ArrayList<KeyAmount>();
            for (var e : ds.out().entrySet()) {
                int kid = id(e.getKey());
                if (kid >= 0) outList.add(new KeyAmount(kid, e.getValue()));
                totalProduced.merge(e.getKey(), e.getValue(), BigInteger::add);
                running.merge(e.getKey(), e.getValue(), BigInteger::add);
            }

            var stockDeltas = new ArrayList<StockDelta>();
            var tracked = new LinkedHashSet<>(ringKeyOrder);
            tracked.addAll(ds.cycleIn().keySet());
            tracked.addAll(ds.out().keySet());
            for (var k : tracked) {
                int kid = id(k);
                if (kid < 0) continue;
                BigInteger b = beforeSnap.getOrDefault(k, BigInteger.ZERO);
                BigInteger a = running.getOrDefault(k, BigInteger.ZERO);
                stockDeltas.add(new StockDelta(kid, b, a));
            }
            stepEntries.add(new StepEntry(id(ds.primaryOut()), id(ds.primaryIn()), ds.crafts(),
                    cInList, eInList, outList, stockDeltas, ds.merged()));
        }

        // 6. Compute outer demand for cycle products (final output + non-cycle pattern inputs).
        var outerDemand = new LinkedHashMap<AEKey, BigInteger>();
        if (finalOutputKey != null && finalOutputAmt.signum() > 0) {
            outerDemand.merge(finalOutputKey, finalOutputAmt, BigInteger::add);
        }
        for (var entry : patternTimes.entrySet()) {
            var p = entry.getKey();
            var times = entry.getValue();
            if (p == null || times == null || times.signum() <= 0) continue;
            if (matchedCyclePatterns.contains(p)
                    || (p.getDefinition() != null && cyclePatternDefs.contains(p.getDefinition()))) continue;
            for (var input : p.getInputs()) {
                var choices = input.getPossibleInputs();
                for (var ch : choices) {
                    if (ch != null && ch.amount() > 0 && totalProduced.containsKey(ch.what())) {
                        BigInteger req = BigInteger.valueOf(ch.amount())
                                .multiply(BigInteger.valueOf(input.getMultiplier()))
                                .multiply(times);
                        outerDemand.merge(ch.what(), req, BigInteger::add);
                        break;
                    }
                }
            }
        }

        // 7. Build seeds, externals, ringNodes, and conservation ledger.
        var seedEntries = new ArrayList<SeedEntry>();
        var seedKeys = new LinkedHashSet<AEKey>();
        for (var e : cycle.minimumSeeds().entrySet()) {
            int kid = id(e.getKey());
            if (kid < 0) continue;
            seedKeys.add(e.getKey());
            BigInteger req = BigInteger.valueOf(e.getValue());
            BigInteger miss = missingAmounts.getOrDefault(e.getKey(), BigInteger.ZERO);
            BigInteger shortfall = plan.simulation() && miss.signum() > 0 ? miss.min(req) : BigInteger.ZERO;
            BigInteger avail = req.subtract(shortfall);
            seedEntries.add(new SeedEntry(kid, req, avail, shortfall));
        }

        var externalEntries = new ArrayList<ExternalEntry>();
        for (var e : externalTotals.entrySet()) {
            int kid = id(e.getKey());
            if (kid >= 0) {
                externalEntries.add(new ExternalEntry(kid, e.getValue(), externalFirstStep.getOrDefault(e.getKey(), 0)));
            }
        }

        var ledgerKeys = new LinkedHashSet<AEKey>();
        ledgerKeys.addAll(ringKeyOrder);
        ledgerKeys.addAll(totalProduced.keySet());
        ledgerKeys.addAll(externalTotals.keySet());

        var deliveredKeys = new LinkedHashSet<AEKey>();
        var ledgerRows = new ArrayList<LedgerRow>();
        for (var k : ledgerKeys) {
            int kid = id(k);
            if (kid < 0) continue;
            boolean isSeed = seedKeys.contains(k);
            boolean isExt = externalTotals.containsKey(k) && !protectedKeys.contains(k) && !totalProduced.containsKey(k);
            BigInteger seedAmt = initialStock.getOrDefault(k, BigInteger.ZERO);
            BigInteger prod = totalProduced.getOrDefault(k, BigInteger.ZERO);
            BigInteger cons = totalConsumed.getOrDefault(k, BigInteger.ZERO);
            BigInteger ending = running.getOrDefault(k, BigInteger.ZERO).max(BigInteger.ZERO);
            BigInteger reserve = cycle.seedPolicy() == AelisCycleSeedPolicy.PRESERVE_MINIMUM
                    ? BigInteger.valueOf(cycle.minimumSeeds().getOrDefault(k, 0L)) : BigInteger.ZERO;
            BigInteger maxDeliverable = ending.subtract(reserve).max(BigInteger.ZERO);
            BigInteger demand = outerDemand.getOrDefault(k, BigInteger.ZERO);
            BigInteger delivered = isExt ? BigInteger.ZERO : maxDeliverable.min(demand);
            if (delivered.signum() > 0) deliveredKeys.add(k);
            BigInteger retained = isExt ? BigInteger.ZERO : ending.subtract(delivered).max(BigInteger.ZERO);
            ledgerRows.add(new LedgerRow(kid, seedAmt, prod, cons, delivered, retained,
                    isSeed, isExt, delivered.signum() > 0 || k.equals(finalOutputKey)));
        }

        var ringNodes = new ArrayList<RingNode>();
        for (var k : ringKeyOrder) {
            int kid = id(k);
            if (kid < 0) continue;
            ringNodes.add(new RingNode(kid, seedKeys.contains(k),
                    deliveredKeys.contains(k) || k.equals(finalOutputKey),
                    selfReplenishing.contains(k)));
        }

        return new AelisCyclePreview(
                List.copyOf(keyIds.keySet()),
                seedEntries,
                externalEntries,
                stepEntries,
                ringNodes,
                ledgerRows,
                cycle.seedPolicy(),
                totalFirings,
                !plan.simulation(),
                folded);
    }

    /** Degraded preview when only cyclic amounts exist (e.g. incomplete simulation / missing seeds). */
    private static AelisCyclePreview buildFallbackFromAmounts(ICraftingPlan plan) {
        var cyclicAmounts = AelisCycleExecutionApi.getExactCyclicCraftAmounts(plan);
        if (cyclicAmounts.isEmpty()) return AelisCyclePreview.EMPTY;
        var builder = new AelisCyclePreviewBuilder();
        var missingAmounts = new LinkedHashMap<AEKey, BigInteger>();
        plan.missingItems().forEach(entry -> missingAmounts.put(entry.getKey(), BigInteger.valueOf(entry.getLongValue())));
        var storedAmounts = AelisExactCraftingPlanApi.getStoredAmounts(plan);
        var finalKey = plan.finalOutput().what();
        var finalAmt = AelisExactCraftingPlanApi.getFinalOutputAmount(plan);

        var ringNodes = new ArrayList<RingNode>();
        var seeds = new ArrayList<SeedEntry>();
        var ledger = new ArrayList<LedgerRow>();
        var total = BigInteger.ZERO;

        for (var entry : cyclicAmounts.entrySet()) {
            if (entry.getValue() == null || entry.getValue().signum() <= 0) continue;
            int kid = builder.id(entry.getKey());
            if (kid < 0) break;
            total = total.add(entry.getValue());
            BigInteger miss = missingAmounts.getOrDefault(entry.getKey(), BigInteger.ZERO);
            BigInteger avail = storedAmounts.getOrDefault(entry.getKey(), BigInteger.ZERO);
            boolean isTarget = entry.getKey().equals(finalKey);
            if (ringNodes.size() < AelisCyclePreview.MAX_RING_NODES) {
                ringNodes.add(new RingNode(kid, miss.signum() > 0 || avail.signum() > 0, isTarget, false));
            }
            if (miss.signum() > 0) {
                seeds.add(new SeedEntry(kid, avail.add(miss), avail, miss));
            }
            BigInteger deliv = isTarget ? finalAmt.min(entry.getValue()) : BigInteger.ZERO;
            ledger.add(new LedgerRow(kid, avail, entry.getValue(), BigInteger.ZERO, deliv,
                    BigInteger.ZERO, miss.signum() > 0, false, isTarget));
        }
        if (ringNodes.isEmpty()) return AelisCyclePreview.EMPTY;
        return new AelisCyclePreview(List.copyOf(builder.keyIds.keySet()), seeds, List.of(), List.of(),
                ringNodes, ledger, AelisCycleSeedPolicy.PRESERVE_MINIMUM, total, false, false);
    }

    private static IPatternDetails findMatchingPattern(Set<IPatternDetails> patterns,
            Set<AEKey> requiredCycleInputs, Map<AEKey, Long> expectedOutputs) {
        for (var p : patterns) {
            if (p == null) continue;
            if (expectedOutputs != null && !expectedOutputs.isEmpty()) {
                var outKeys = new LinkedHashSet<AEKey>();
                for (var gs : p.getOutputs()) if (gs != null && gs.amount() > 0) outKeys.add(gs.what());
                if (!outKeys.equals(expectedOutputs.keySet())) continue;
            }
            boolean hasInputs = true;
            for (var req : requiredCycleInputs) {
                boolean found = false;
                for (var in : p.getInputs()) {
                    for (var ch : in.getPossibleInputs()) {
                        if (ch != null && req.equals(ch.what())) { found = true; break; }
                    }
                    if (found) break;
                }
                if (!found) { hasInputs = false; break; }
            }
            if (hasInputs) return p;
        }
        return null;
    }

    private static AEKey pickExternalKey(appeng.api.stacks.GenericStack[] choices,
            Map<AEKey, BigInteger> stored, Map<AEKey, BigInteger> missing) {
        for (var ch : choices) {
            if (ch != null && (stored.containsKey(ch.what()) || missing.containsKey(ch.what()))) return ch.what();
        }
        return choices[0] == null ? null : choices[0].what();
    }

    private static long chosenAmount(appeng.api.stacks.GenericStack[] choices, AEKey key) {
        if (key == null) return 0;
        for (var ch : choices) {
            if (ch != null && key.equals(ch.what())) return ch.amount();
        }
        return choices[0] == null ? 0 : choices[0].amount();
    }
}
