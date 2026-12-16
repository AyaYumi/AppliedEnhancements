package com.github.appliedenhancements.crafting.aelis;

import appeng.api.config.Actionable;
import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.crafting.ICraftingService;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.CraftBranchFailure;
import appeng.crafting.CraftingCalculation;
import appeng.crafting.CraftingTreeNode;
import appeng.crafting.CraftingTreeProcess;
import appeng.crafting.execution.CraftingCpuHelper;
import appeng.crafting.inv.ChildCraftingSimulationState;
import appeng.crafting.inv.CraftingSimulationState;
import com.appliedenhancements.mixin.CraftingSimulationStateLongSafetyAccessor;
import com.appliedenhancements.runtime.CraftingPlannerIntervention;
import com.appliedenhancements.runtime.ExactCraftingBytes;
import com.appliedenhancements.storage.InfiniteStorageSupport;
import com.github.appliedenhancements.integration.ae2.AelisBigIntegerCraftingTracker;
import com.github.appliedenhancements.integration.ae2.AelisCraftingTreeNodeBridge;
import com.github.appliedenhancements.integration.ae2.AelisCraftingTreeProcessBridge;
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** Depth-first execution of AE2's occurrence tree with a single disposable inventory per request. */
public final class AelisCompatibilityExecutor {
    private final CraftingCalculation job;
    private final ICraftingService craftingService;
    private final Inventory inventory;
    private final KeyCounter missing = new KeyCounter();
    private final ArrayDeque<Frame> stack = new ArrayDeque<>();
    private final IdentityHashMap<AelisCraftingTreeProcessBridge, Boolean> changedPossible = new IdentityHashMap<>();

    private AelisCompatibilityExecutor(CraftingCalculation job, CraftingSimulationState parent) {
        this.job = job;
        this.craftingService = job instanceof AelisTreeTraversal.Calculation calc ? calc.aelis$craftingService() : null;
        this.inventory = new Inventory(parent);
    }

    public static void request(CraftingTreeNode node, CraftingSimulationState parent, long times, KeyCounter returns)
            throws CraftBranchFailure, InterruptedException {
        var bridge = (AelisCraftingTreeNodeBridge) node;
        var executor = new AelisCompatibilityExecutor(bridge.molecularmanipulator$getJob(), parent);
        var staged = returns == null ? null : new KeyCounter();
        executor.run(new NodeFrame(bridge, times, staged), parent);
        if (returns != null) returns.addAll(staged);
    }

    public static void request(CraftingTreeProcess process, CraftingSimulationState parent, long times)
            throws CraftBranchFailure, InterruptedException {
        var node = ((AelisTreeTraversal.ParentProcess) process).aelis$parentNode();
        var job = ((AelisCraftingTreeNodeBridge) node).molecularmanipulator$getJob();
        new AelisCompatibilityExecutor(job, parent).run(
                new ProcessFrame((AelisCraftingTreeProcessBridge) process, times), parent);
    }

    private void run(Frame root, CraftingSimulationState parent) throws CraftBranchFailure, InterruptedException {
        stack.push(root);
        boolean committed = false;
        try {
            while (!stack.isEmpty()) {
                ((AelisTreeTraversal.Calculation) job).aelis$compatibilityStep();
                try {
                    stack.peek().step(this);
                } catch (CraftBranchFailure failure) {
                    while (!stack.isEmpty() && !(stack.peek() instanceof NodeFrame node && node.trial != null)) {
                        stack.pop();
                    }
                    if (stack.isEmpty()) throw failure;
                    var node = (NodeFrame) stack.peek();
                    inventory.finish(node.trial, false);
                    node.trial = null;
                    node.awaitingOutput = false;
                    node.candidate++;
                }
            }
            inventory.applyDiff(parent);
            if (CraftingPlannerIntervention.stagesMissing() && parent instanceof AelisBigIntegerCraftingTracker tracker) {
                for (var entry : missing) {
                    tracker.appliedenhancements$recordBigIntegerMissing(entry.getKey(), BigInteger.valueOf(entry.getLongValue()));
                }
            } else {
                job.getMissingItems().addAll(missing);
            }
            committed = true;
        } finally {
            if (!committed) changedPossible.forEach(AelisCraftingTreeProcessBridge::molecularmanipulator$setPossible);
        }
    }

    private interface Frame {
        void step(AelisCompatibilityExecutor executor) throws CraftBranchFailure, InterruptedException;
    }

    private static final class NodeFrame implements Frame {
        final AelisCraftingTreeNodeBridge node;
        final AEKey key;
        final KeyCounter returns;
        long remaining;
        List<CraftingTreeProcess> candidates;
        int candidate;
        boolean awaitingOutput;
        Savepoint trial;

        NodeFrame(AelisCraftingTreeNodeBridge node, long times, KeyCounter returns) {
            this.node = node;
            this.key = node.molecularmanipulator$getWhat();
            this.remaining = times;
            this.returns = returns;
        }

        private void addReturn(AEKey template, long times) {
            if (returns == null || times == 0) return;
            var key = node.molecularmanipulator$getParentInput().getRemainingKey(template);
            if (key != null) returns.set(key, Math.addExact(returns.get(key), times));
        }

        @Override public void step(AelisCompatibilityExecutor e) throws CraftBranchFailure, InterruptedException {
            var inv = e.inventory;
            if (candidates == null) {
                long amount = node.molecularmanipulator$getAmount();
                long requested = remaining;
                if (AelisDynamicPatterns.hasDynamicRequestPattern(e.craftingService, key)) {
                    AelisDynamicPatterns.clearDynamicRequestProcesses(node);
                    node.aelis$nativeRequest(inv, remaining, returns);
                    e.stack.pop();
                    return;
                }
                inv.account(() -> inv.addStackBytes(key, amount, requested));
                if (amount == 0) {
                    addReturn(key, remaining);
                    e.stack.pop();
                    return;
                }
                for (var template : node.molecularmanipulator$getValidItemTemplates(inv)) {
                    if (template.amount() < 0) throw new IllegalArgumentException("Non-positive crafting template amount");
                    if (template.amount() == 0) continue;
                    long wholeTemplates = Math.min(remaining, Long.MAX_VALUE / template.amount());
                    long taken = CraftingCpuHelper.extractTemplates(inv, template, wholeTemplates);
                    addReturn(template.key(), taken);
                    remaining -= taken;
                    if (remaining == 0) {
                        e.stack.pop();
                        return;
                    }
                }
                addReturn(key, remaining);
                remaining = Math.multiplyExact(amount, remaining);
                if (node.molecularmanipulator$canEmit()) {
                    long emitted = remaining;
                    inv.account(() -> inv.emitItems(key, emitted));
                    e.stack.pop();
                    return;
                }
                node.molecularmanipulator$buildChildPatterns();
                candidates = node.molecularmanipulator$getProcesses();
            }

            boolean multiple = candidates.size() > 1;
            while (candidate < candidates.size()) {
                var process = (AelisCraftingTreeProcessBridge) candidates.get(candidate);
                if (awaitingOutput) {
                    long extracted = inv.extract(key, remaining, Actionable.MODULATE);
                    if (multiple) {
                        inv.finish(trial, extracted != 0);
                        trial = null;
                    }
                    awaitingOutput = false;
                    if (extracted == 0) {
                        if (!multiple) throw new IllegalStateException("Crafting pattern produced none of " + key);
                        e.changedPossible.putIfAbsent(process, process.molecularmanipulator$isPossible());
                        process.molecularmanipulator$setPossible(false);
                    }
                    remaining -= extracted;
                    if (remaining == 0) {
                        e.stack.pop();
                        return;
                    }
                }
                if (!process.molecularmanipulator$isPossible()) {
                    candidate++;
                    continue;
                }
                long times = 1;
                if (multiple) {
                    trial = inv.mark();
                } else if (!process.molecularmanipulator$limitsQuantity()) {
                    long output = 0;
                    for (var product : process.molecularmanipulator$getDetails().getOutputs()) {
                        if (key.matches(product)) output = Math.addExact(output, product.amount());
                    }
                    if (output <= 0) throw new IllegalStateException("No crafting output for " + key);
                    times = 1 + (remaining - 1) / output;
                }
                awaitingOutput = true;
                e.stack.push(new ProcessFrame(process, times));
                return;
            }
            if (!e.job.isSimulation()) throw new CraftBranchFailure(key, remaining);
            long shortage = remaining;
            inv.account(() -> e.missing.set(key, Math.addExact(e.missing.get(key), shortage)));
            e.stack.pop();
        }
    }

    private static final class ProcessFrame implements Frame {
        final AelisCraftingTreeProcessBridge process;
        final long times;
        final Iterator<Map.Entry<CraftingTreeNode, Long>> inputs;
        final KeyCounter returns;

        ProcessFrame(AelisCraftingTreeProcessBridge process, long times) {
            this.process = process;
            this.times = times;
            inputs = process.molecularmanipulator$getChildNodes().entrySet().iterator();
            returns = process.molecularmanipulator$hasContainerItems() ? new KeyCounter() : null;
        }

        @Override public void step(AelisCompatibilityExecutor e) {
            if (inputs.hasNext()) {
                var input = inputs.next();
                e.stack.push(new NodeFrame((AelisCraftingTreeNodeBridge) input.getKey(),
                        Math.multiplyExact(times, input.getValue()), returns));
                return;
            }
            var inv = e.inventory;
            if (returns != null) {
                for (var entry : returns) {
                    var key = entry.getKey();
                    long count = entry.getLongValue();
                    inv.insert(key, count, Actionable.MODULATE);
                    inv.account(() -> inv.addStackBytes(key, count, 1));
                }
            }
            var pattern = process.molecularmanipulator$getDetails();
            for (var out : pattern.getOutputs()) {
                inv.insert(out.what(), Math.multiplyExact(times, out.amount()), Actionable.MODULATE);
            }
            inv.account(() -> {
                Math.addExact(inv.caches().appliedenhancements$getCrafts().getOrDefault(pattern, 0L), times);
                inv.addCrafting(pattern, times);
                ExactCraftingBytes.addBytes(inv, times);
            });
            e.stack.pop();
        }
    }

    private record Savepoint(int changes, int accounts) {}
    private record Change(AEKey key, long stock, long required) {}

    /** Stock and peak extraction are visible immediately. Accounting is replayed when the outer trial commits. */
    private static final class Inventory extends ChildCraftingSimulationState {
        private final ArrayList<Change> changes = new ArrayList<>();
        private final ArrayList<Runnable> accounts = new ArrayList<>();
        private int trials;

        Inventory(CraftingSimulationState parent) { super(parent); }

        CraftingSimulationStateLongSafetyAccessor caches() {
            return (CraftingSimulationStateLongSafetyAccessor) (Object) this;
        }

        Savepoint mark() {
            trials++;
            return new Savepoint(changes.size(), accounts.size());
        }

        void finish(Savepoint mark, boolean commit) {
            if (!commit) {
                for (int i = changes.size() - 1; i >= mark.changes(); i--) {
                    var old = changes.remove(changes.size() - 1);
                    caches().appliedenhancements$getModifiableCache().set(old.key(), old.stock());
                    caches().appliedenhancements$getRequiredExtract().set(old.key(), old.required());
                }
                accounts.subList(mark.accounts(), accounts.size()).clear();
            }
            if (--trials == 0) {
                changes.clear();
                accounts.forEach(Runnable::run);
                accounts.clear();
            }
        }

        void account(Runnable operation) {
            if (trials == 0) operation.run();
            else accounts.add(operation);
        }

        private void remember(AEKey key, long stock) {
            if (trials > 0) changes.add(new Change(key, stock, caches().appliedenhancements$getRequiredExtract().get(key)));
        }

        @Override public long extract(AEKey key, long amount, Actionable mode) {
            if (mode == Actionable.SIMULATE) return super.extract(key, amount, mode);
            if (trials > 0 && InfiniteStorageSupport.isInfinite(this, key)) {
                account(() -> super.extract(key, amount, mode));
                return amount;
            }
            if (trials > 0) remember(key, super.extract(key, Long.MAX_VALUE, Actionable.SIMULATE));
            return super.extract(key, amount, mode);
        }

        @Override public void insert(AEKey key, long amount, Actionable mode) {
            if (mode == Actionable.MODULATE && !InfiniteStorageSupport.isInfinite(this, key)) {
                long stock = super.extract(key, Long.MAX_VALUE, Actionable.SIMULATE);
                Math.addExact(stock, amount);
                remember(key, stock);
            }
            super.insert(key, amount, mode);
        }

        @Override public void addCrafting(IPatternDetails details, long count) {
            account(() -> super.addCrafting(details, count));
        }

        @Override public void emitItems(AEKey what, long amount) {
            account(() -> super.emitItems(what, amount));
        }
    }
}
