package com.appliedenhancements.client.plan;

import appeng.api.stacks.AEKey;
import com.appliedenhancements.api.AelisCycleSeedPolicy;
import com.appliedenhancements.plan.AelisCyclePreview;
import com.appliedenhancements.plan.AelisPlanGraph;
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Classifies nodes inside cyclic SCC groups into main catalytic recipe nodes, catalysts (with exact
 * borrowed & retained seed amounts), and slim intermediate carrier nodes so the main crafting tree
 * can render cycles compactly in-place without execution step simulation.
 */
public final class AelisGraphCycleRoles {
    public static final AelisGraphCycleRoles EMPTY = new AelisGraphCycleRoles(
            Map.of(), Map.of(), AelisCycleSeedPolicy.PRESERVE_MINIMUM);

    public record NodeRole(
            int node,
            boolean inCycle,
            boolean mainRecipe,
            boolean catalyst,
            boolean intermediate,
            int carrierParent,
            boolean deliversExternally,
            BigInteger seedRequired,
            BigInteger seedShortfall,
            BigInteger retained,
            BigInteger delivered) {

        public boolean hasSeedNumbers() {
            return seedRequired.signum() > 0 || retained.signum() > 0 || seedShortfall.signum() > 0;
        }
    }

    public record GroupSummary(
            int groupId,
            int catalystCount,
            int mainRecipeCount,
            AelisCycleSeedPolicy seedPolicy) {}

    private final Map<Integer, NodeRole> rolesByNode;
    private final Map<Integer, GroupSummary> summariesByFirstNode;
    private final AelisCycleSeedPolicy seedPolicy;

    private AelisGraphCycleRoles(Map<Integer, NodeRole> rolesByNode,
            Map<Integer, GroupSummary> summariesByFirstNode, AelisCycleSeedPolicy seedPolicy) {
        this.rolesByNode = rolesByNode;
        this.summariesByFirstNode = summariesByFirstNode;
        this.seedPolicy = seedPolicy == null ? AelisCycleSeedPolicy.PRESERVE_MINIMUM : seedPolicy;
    }

    public NodeRole role(int node) {
        return rolesByNode.get(node);
    }

    public boolean isIntermediate(int node) {
        var r = rolesByNode.get(node);
        return r != null && r.intermediate();
    }

    public boolean isMainRecipe(int node) {
        var r = rolesByNode.get(node);
        return r != null && r.mainRecipe();
    }

    public boolean isCatalyst(int node) {
        var r = rolesByNode.get(node);
        return r != null && r.catalyst();
    }

    public int carrierParent(int node) {
        var r = rolesByNode.get(node);
        return r == null ? -1 : r.carrierParent();
    }

    public GroupSummary summaryForGroup(List<Integer> groupNodes) {
        if (groupNodes == null || groupNodes.isEmpty()) return null;
        return summariesByFirstNode.get(groupNodes.getFirst());
    }

    public AelisCycleSeedPolicy seedPolicy() {
        return seedPolicy;
    }

    public boolean isEmpty() {
        return rolesByNode.isEmpty();
    }

    /**
     * Analyzes cyclic SCC groups in {@code graph} and enriches them with exact borrowed/retained seed
     * amounts from {@code preview} when available.
     */
    public static AelisGraphCycleRoles analyze(AelisPlanGraph graph, AelisCyclePreview preview) {
        if (graph == null || graph.keys().isEmpty()) return EMPTY;
        int n = graph.keys().size();

        // Build proven adjacency (matching AelisGraphLayout.analyzeScc).
        var forward = new ArrayList<List<Integer>>(n);
        var reverse = new ArrayList<List<Integer>>(n);
        var allReverse = new ArrayList<List<Integer>>(n);
        for (int i = 0; i < n; i++) {
            forward.add(new ArrayList<>());
            reverse.add(new ArrayList<>());
            allReverse.add(new ArrayList<>());
        }
        var provenEdgeSet = new HashSet<Long>(graph.edges().size() * 2);
        for (var edge : graph.edges()) {
            allReverse.get(edge.input()).add(edge.consumer());
            if (edge.alternative()) continue;
            forward.get(edge.consumer()).add(edge.input());
            reverse.get(edge.input()).add(edge.consumer());
            provenEdgeSet.add(edgeKey(edge.consumer(), edge.input()));
        }

        // Kosaraju SCC on proven edges.
        var seen = new boolean[n];
        var order = new ArrayList<Integer>(n);
        for (int start = 0; start < n; start++) {
            if (seen[start]) continue;
            var stack = new ArrayDeque<int[]>();
            seen[start] = true;
            stack.push(new int[] {start, 0});
            while (!stack.isEmpty()) {
                var frame = stack.peek();
                var next = forward.get(frame[0]);
                if (frame[1] == next.size()) {
                    order.add(frame[0]);
                    stack.pop();
                } else {
                    int child = next.get(frame[1]++);
                    if (!seen[child]) {
                        seen[child] = true;
                        stack.push(new int[] {child, 0});
                    }
                }
            }
        }
        int[] groupOf = new int[n];
        Arrays.fill(groupOf, -1);
        var members = new ArrayList<List<Integer>>();
        for (int i = order.size() - 1; i >= 0; i--) {
            int start = order.get(i);
            if (groupOf[start] >= 0) continue;
            int id = members.size();
            var group = new ArrayList<Integer>();
            var stack = new ArrayDeque<Integer>();
            stack.push(start);
            groupOf[start] = id;
            while (!stack.isEmpty()) {
                int node = stack.pop();
                group.add(node);
                for (int parent : reverse.get(node)) {
                    if (groupOf[parent] < 0) {
                        groupOf[parent] = id;
                        stack.push(parent);
                    }
                }
            }
            group.sort(Integer::compareTo);
            members.add(List.copyOf(group));
        }

        boolean[] cyclic = new boolean[members.size()];
        for (int g = 0; g < members.size(); g++) {
            cyclic[g] = members.get(g).size() > 1;
        }
        for (var edge : graph.edges()) {
            if (!edge.alternative() && edge.consumer() == edge.input()) {
                cyclic[groupOf[edge.consumer()]] = true;
            }
        }

        // Index preview entries by AEKey.
        var seedByKey = new HashMap<AEKey, AelisCyclePreview.SeedEntry>();
        var ledgerByKey = new HashMap<AEKey, AelisCyclePreview.LedgerRow>();
        var ringByKey = new HashMap<AEKey, AelisCyclePreview.RingNode>();
        var policy = AelisCycleSeedPolicy.PRESERVE_MINIMUM;
        if (preview != null && !preview.isEmpty()) {
            policy = preview.seedPolicy();
            var pKeys = preview.keys();
            for (var s : preview.seeds()) seedByKey.put(pKeys.get(s.keyIndex()), s);
            for (var l : preview.ledger()) ledgerByKey.put(pKeys.get(l.keyIndex()), l);
            for (var r : preview.ringNodes()) ringByKey.put(pKeys.get(r.keyIndex()), r);
        }

        var roles = new HashMap<Integer, NodeRole>();
        var summaries = new HashMap<Integer, GroupSummary>();

        for (int g = 0; g < members.size(); g++) {
            if (!cyclic[g]) continue;
            var group = members.get(g);
            var groupSet = new HashSet<>(group);
            var prelimMain = new HashSet<Integer>();
            var isCatMap = new HashMap<Integer, Boolean>();
            var deliversExtMap = new HashMap<Integer, Boolean>();
            var seedReqMap = new HashMap<Integer, BigInteger>();
            var shortMap = new HashMap<Integer, BigInteger>();
            var retMap = new HashMap<Integer, BigInteger>();
            var delivMap = new HashMap<Integer, BigInteger>();

            for (int u : group) {
                var key = graph.keys().get(u);
                var seedEntry = seedByKey.get(key);
                var ledger = ledgerByKey.get(key);
                var ring = ringByKey.get(key);

                BigInteger seedReq = seedEntry != null ? seedEntry.required() : BigInteger.ZERO;
                if (ledger != null && ledger.seed().compareTo(seedReq) > 0) seedReq = ledger.seed();
                BigInteger shortfall = seedEntry != null ? seedEntry.shortfall() : BigInteger.ZERO;
                BigInteger retained = ledger != null ? ledger.retained() : BigInteger.ZERO;
                BigInteger delivered = ledger != null ? ledger.delivered() : BigInteger.ZERO;

                boolean catalyst = seedReq.signum() > 0 || retained.signum() > 0 || shortfall.signum() > 0
                        || (ledger != null && ledger.isSeed())
                        || (ring != null && (ring.seed() || ring.selfReplenishing()));

                boolean hasExtInput = false;
                for (int v : forward.get(u)) {
                    if (!groupSet.contains(v)) {
                        hasExtInput = true;
                        break;
                    }
                }
                boolean hasExtConsumer = u == graph.root();
                if (!hasExtConsumer) {
                    for (int p : allReverse.get(u)) {
                        if (!groupSet.contains(p)) {
                            hasExtConsumer = true;
                            break;
                        }
                    }
                }

                boolean main = hasExtInput || hasExtConsumer || catalyst;
                if (main) prelimMain.add(u);
                isCatMap.put(u, catalyst);
                deliversExtMap.put(u, hasExtConsumer || delivered.signum() > 0);
                seedReqMap.put(u, seedReq);
                shortMap.put(u, shortfall);
                retMap.put(u, retained);
                delivMap.put(u, delivered);
            }

            // Fallback: never hide/demote every node in a cycle.
            if (prelimMain.isEmpty()) prelimMain.addAll(group);

            // Order mains deterministically so pairing tie-breaks prefer primary catalytic targets.
            var orderedMains = new ArrayList<>(prelimMain);
            orderedMains.sort(Comparator
                    .<Integer>comparingInt(u -> u == graph.root() ? 0
                            : deliversExtMap.getOrDefault(u, false) ? 1
                            : isCatMap.getOrDefault(u, false) ? 2 : 3)
                    .thenComparingInt(Integer::intValue));

            int catalystCount = 0;
            for (int u : group) {
                boolean main = prelimMain.contains(u);
                boolean cat = isCatMap.getOrDefault(u, false);
                if (cat) catalystCount++;
                int parent = -1;
                if (!main) {
                    int bestScore = -1;
                    for (int m : orderedMains) {
                        boolean mToU = provenEdgeSet.contains(edgeKey(m, u));
                        boolean uToM = provenEdgeSet.contains(edgeKey(u, m));
                        int score = (mToU && uToM) ? 3 : mToU ? 2 : uToM ? 1 : 0;
                        if (score > bestScore) {
                            bestScore = score;
                            parent = m;
                        }
                    }
                }
                roles.put(u, new NodeRole(
                        u, true, main, cat, !main, parent,
                        deliversExtMap.getOrDefault(u, false),
                        seedReqMap.getOrDefault(u, BigInteger.ZERO),
                        shortMap.getOrDefault(u, BigInteger.ZERO),
                        retMap.getOrDefault(u, BigInteger.ZERO),
                        delivMap.getOrDefault(u, BigInteger.ZERO)));
            }
            summaries.put(group.getFirst(), new GroupSummary(g, catalystCount, orderedMains.size(), policy));
        }

        return roles.isEmpty() ? EMPTY : new AelisGraphCycleRoles(Map.copyOf(roles), Map.copyOf(summaries), policy);
    }

    private static long edgeKey(int from, int to) {
        return ((long) from << 32) | Integer.toUnsignedLong(to);
    }
}
