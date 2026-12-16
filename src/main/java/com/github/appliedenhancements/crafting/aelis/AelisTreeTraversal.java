package com.github.appliedenhancements.crafting.aelis;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.crafting.ICraftingService;
import appeng.api.stacks.AEKey;
import appeng.crafting.CraftingTreeNode;
import appeng.crafting.CraftingTreeProcess;
import com.github.appliedenhancements.integration.ae2.AelisCraftingTreeNodeBridge;
import com.github.appliedenhancements.integration.ae2.AelisCraftingTreeProcessBridge;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** Operations on actual AE2 occurrences, including branches that were built but never selected. */
public final class AelisTreeTraversal {
    private AelisTreeTraversal() {}

    public interface IndexedNode {
        Ancestors aelis$cachedAncestors();
        void aelis$cacheAncestors(Ancestors context);
        CraftingTreeProcess aelis$parentProcess();

        default Ancestors aelis$ancestors() {
            if (aelis$cachedAncestors() != null) return aelis$cachedAncestors();
            var missing = new ArrayDeque<IndexedNode>();
            IndexedNode cursor = this;
            while (cursor != null && cursor.aelis$cachedAncestors() == null) {
                missing.push(cursor);
                var parent = (ParentProcess) cursor.aelis$parentProcess();
                cursor = parent == null ? null : (IndexedNode) parent.aelis$parentNode();
            }
            Ancestors context = cursor == null ? null : cursor.aelis$cachedAncestors();
            while (!missing.isEmpty()) {
                var node = missing.pop();
                var bridge = (AelisCraftingTreeNodeBridge) node;
                context = new Ancestors(context, bridge.molecularmanipulator$getWhat());
                node.aelis$cacheAncestors(context);
            }
            return context;
        }
    }

    public interface ParentProcess {
        CraftingTreeNode aelis$parentNode();
    }

    public interface Calculation {
        ThreadLocal<Calculation> ACTIVE = new ThreadLocal<>();
        void aelis$compatibilityStep() throws InterruptedException;
        Set<AEKey> aelis$patternMisses(ICraftingService service);
        boolean aelis$mayHaveTearCard(Object network, BooleanSupplier inspectProviders);
        default ICraftingService aelis$craftingService() { return null; }
    }

    /** Immutable binary hash trie. Insertions copy at most one branch per differing hash bit. */
    private record Keys(int hash, int bit, Keys zero, Keys one, AEKey[] bucket) {
        private static Keys add(Keys root, AEKey key) {
            int hash = key.hashCode();
            if (root == null) return leaf(hash, key);
            int differing = Integer.highestOneBit(hash ^ root.hash);
            if (Integer.compareUnsigned(differing, root.bit) > 0) {
                Keys added = leaf(hash, key);
                return (hash & differing) == 0
                        ? new Keys(hash, differing, added, root, null)
                        : new Keys(hash, differing, root, added, null);
            }
            if (root.bit == 0) {
                for (var existing : root.bucket) if (existing.equals(key)) return root;
                var bucket = Arrays.copyOf(root.bucket, root.bucket.length + 1);
                bucket[bucket.length - 1] = key;
                return new Keys(hash, 0, null, null, bucket);
            }
            if ((hash & root.bit) == 0) {
                return new Keys(root.hash, root.bit, add(root.zero, key), root.one, null);
            }
            return new Keys(root.hash, root.bit, root.zero, add(root.one, key), null);
        }

        private static Keys leaf(int hash, AEKey key) {
            return new Keys(hash, 0, null, null, new AEKey[]{key});
        }

        private boolean contains(AEKey key) {
            Keys node = this;
            int hash = key.hashCode();
            while (node.bit != 0) node = (hash & node.bit) == 0 ? node.zero : node.one;
            if (node.hash == hash) {
                for (var entry : node.bucket) if (key.equals(entry)) return true;
            }
            return false;
        }
    }

    public static final class Ancestors {
        private final Keys keys;

        public Ancestors(Ancestors parent, AEKey key) {
            keys = Keys.add(parent == null ? null : parent.keys, key);
        }

        public boolean permits(IPatternDetails candidate) {
            for (var output : candidate.getOutputs()) if (keys.contains(output.what())) return false;
            for (var input : candidate.getInputs()) {
                if (keys.contains(input.getPossibleInputs()[0].what())) return false;
            }
            return true;
        }
    }

    public static long count(CraftingTreeNode node, boolean stopAtChoice) {
        var pending = new ArrayDeque<CraftingTreeNode>();
        pending.push(node);
        long count = 0;
        while (!pending.isEmpty()) {
            var current = (AelisCraftingTreeNodeBridge) pending.pop();
            count++;
            var processes = current.molecularmanipulator$getProcesses();
            if (processes == null) continue;
            if (stopAtChoice && processes.size() > 1) return 1;
            for (CraftingTreeProcess process : processes) {
                pending.addAll(((AelisCraftingTreeProcessBridge) process).molecularmanipulator$getChildNodes().keySet());
            }
        }
        return stopAtChoice ? 0 : count;
    }
}
