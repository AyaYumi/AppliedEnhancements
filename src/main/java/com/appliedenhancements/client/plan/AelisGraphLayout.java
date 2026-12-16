package com.appliedenhancements.client.plan;

import com.appliedenhancements.plan.AelisPlanGraph;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Iterative SCC analysis and bounded layout; no recursive unfolding of shared/cyclic recipes. */
public final class AelisGraphLayout {
    public static final int NODE_WIDTH = 116;
    public static final int NODE_HEIGHT = 44;
    static final int CYCLE_SIDE_INSET = 24;
    static final int LARGE_GRAPH = 1024;
    static final NodeSize LARGE_SIZE = new NodeSize(160, 45);
    private static final int LARGE_ROW_WIDTH = 96 * (160 + 18);
    private static final int LARGE_COL_HEIGHT = 64 * (45 + 14);
    private static final double PEER_GAP_VERTICAL = 18;
    private static final double PEER_GAP_HORIZONTAL = 14;

    public enum Orientation { VERTICAL, HORIZONTAL }

    public record Box(int node, double x, double y, int width, int height) {
        public Box(int node, double x, double y) {
            this(node, x, y, NODE_WIDTH, NODE_HEIGHT);
        }
    }

    public record NodeSize(int width, int height) {
        public NodeSize {
            if (width <= 0 || height <= 0) {
                throw new IllegalArgumentException("Node dimensions must be positive");
            }
        }
    }

    public record Group(int id, List<Integer> nodes, boolean cyclic, boolean collapsed,
            double x, double y, double width, double height) {}

    public record Drawing(List<Group> groups, List<Box> boxes, int[] groupOf, Set<Integer> matches,
            Orientation orientation, Map<Integer, Integer> foldedCounts, int[] layerOf) {
        public Drawing(List<Group> groups, List<Box> boxes, int[] groupOf, Set<Integer> matches) {
            this(groups, boxes, groupOf, matches, Orientation.VERTICAL, Map.of(), new int[0]);
        }
    }

    private static final NodeSize DEFAULT_SIZE = new NodeSize(NODE_WIDTH, NODE_HEIGHT);

    private AelisGraphLayout() {}

    public static Drawing build(AelisPlanGraph graph, Set<Integer> matches, Set<Integer> collapsed) {
        return build(graph, matches, collapsed, Map.of());
    }

    public static Drawing build(AelisPlanGraph graph, Set<Integer> matches, Set<Integer> collapsed,
            Map<Integer, NodeSize> sizes) {
        return buildLegacy(graph, matches, collapsed, sizes, false);
    }

    static Drawing buildCentered(AelisPlanGraph graph, Set<Integer> matches, Set<Integer> collapsed,
            Map<Integer, NodeSize> sizes) {
        return buildTree(graph, matches, collapsed, Set.of(), Set.of(), sizes, Orientation.VERTICAL);
    }

    /**
     * Enhanced Sugiyama-style layout with longest-path layering, barycenter crossing reduction,
     * parent-aligned cluster placement, horizontal/vertical orientation, ordinary subtree folding,
     * and optional hiding of pure in-stock leaf branches.
     */
    public static Drawing buildTree(AelisPlanGraph graph, Set<Integer> matches, Set<Integer> collapsedCycles,
            Set<Integer> foldedBranches, Set<Integer> satisfiedNodes, Map<Integer, NodeSize> sizes,
            Orientation orientation) {
        return buildTree(graph, matches, collapsedCycles, foldedBranches, satisfiedNodes, sizes, orientation, null);
    }

    /**
     * Enhanced Sugiyama-style layout with optional cyclic role-tier arrangement (main catalytic
     * recipes on top, slim intermediate carriers directly underneath).
     */
    public static Drawing buildTree(AelisPlanGraph graph, Set<Integer> matches, Set<Integer> collapsedCycles,
            Set<Integer> foldedBranches, Set<Integer> satisfiedNodes, Map<Integer, NodeSize> sizes,
            Orientation orientation, AelisGraphCycleRoles cycleRoles) {
        int n = graph.keys().size();
        var dir = orientation == null ? Orientation.VERTICAL : orientation;
        if (n == 0) {
            return new Drawing(List.of(), List.of(), new int[0], Set.of(), dir, Map.of(), new int[0]);
        }
        var nodeSizes = new NodeSize[n];
        boolean tiled = n >= LARGE_GRAPH;
        NodeSize defaultSize = tiled ? LARGE_SIZE : DEFAULT_SIZE;
        for (int node = 0; node < n; node++) nodeSizes[node] = sizes.getOrDefault(node, defaultSize);

        var scc = analyzeScc(graph);
        int groupCount = scc.members.size();
        int rootGroup = scc.groupOf[graph.root()];

        // 1. Base visibility from matches (keeps matched nodes' downstream + upstream to root).
        var baseVisible = computeBaseVisible(n, groupCount, scc, matches);

        // 2. Optionally prune pure satisfied-from-stock subtrees bottom-up (never prune root or matches).
        if (satisfiedNodes != null && !satisfiedNodes.isEmpty()) {
            pruneSatisfiedSubtrees(baseVisible, rootGroup, scc, matches, satisfiedNodes);
        }

        // 3. Apply ordinary subtree folding (non-cyclic groups in foldedBranches stop downward traversal).
        var foldedGroupIds = new HashSet<Integer>();
        if (foldedBranches != null && !foldedBranches.isEmpty()) {
            for (int node : foldedBranches) {
                if (node >= 0 && node < n) {
                    int g = scc.groupOf[node];
                    if (!scc.cyclic[g]) foldedGroupIds.add(g);
                }
            }
        }
        var visible = new HashSet<Integer>();
        if (!baseVisible.isEmpty()) {
            var queue = new ArrayDeque<Integer>();
            if (baseVisible.contains(rootGroup)) {
                visible.add(rootGroup);
                queue.add(rootGroup);
            }
            // Also include any visible groups with no visible parent (e.g. disconnected entries).
            for (int g : baseVisible) {
                boolean hasVisibleParent = false;
                for (int p : scc.parents.get(g)) {
                    if (baseVisible.contains(p)) { hasVisibleParent = true; break; }
                }
                if (!hasVisibleParent && visible.add(g)) queue.add(g);
            }
            while (!queue.isEmpty()) {
                int g = queue.remove();
                if (foldedGroupIds.contains(g)) continue;
                for (int child : scc.children.get(g)) {
                    if (baseVisible.contains(child) && visible.add(child)) queue.add(child);
                }
            }
        }

        // Count hidden nodes (or folded direct links if shared elsewhere) for each folded group.
        var foldedCounts = new HashMap<Integer, Integer>();
        for (int g : foldedGroupIds) {
            if (!visible.contains(g)) continue;
            int hiddenNodes = 0;
            int directLinks = 0;
            var seenSub = new HashSet<Integer>();
            var queue = new ArrayDeque<Integer>();
            for (int child : scc.children.get(g)) {
                if (!baseVisible.contains(child)) continue;
                directLinks++;
                if (seenSub.add(child)) queue.add(child);
            }
            while (!queue.isEmpty()) {
                int cur = queue.remove();
                if (!visible.contains(cur)) hiddenNodes += scc.members.get(cur).size();
                for (int next : scc.children.get(cur)) {
                    if (baseVisible.contains(next) && seenSub.add(next)) queue.add(next);
                }
            }
            int badge = hiddenNodes > 0 ? hiddenNodes : directLinks;
            if (badge > 0) foldedCounts.put(scc.members.get(g).get(0), badge);
        }

        // 4. Longest-path layering on the proven (non-alternative) SCC DAG, then BFS fallback for alternative-only nodes.
        int[] depth = computeLongestPathLayers(groupCount, rootGroup, visible, scc);
        int maxLayer = 0;
        for (int g : visible) maxLayer = Math.max(maxLayer, depth[g]);
        var layers = new ArrayList<List<Integer>>(maxLayer + 1);
        for (int l = 0; l <= maxLayer; l++) layers.add(new ArrayList<>());

        // Seed each layer in DFS preorder from root so subtrees naturally start adjacent.
        var dfsOrder = dfsPreorder(groupCount, rootGroup, visible, scc);
        for (int g : dfsOrder) layers.get(depth[g]).add(g);

        // 5. Barycenter crossing reduction.
        int sweeps = tiled ? 1 : 4;
        reduceCrossings(layers, depth, scc, groupCount, sweeps);

        // 6. Measure each visible group's internal dimensions & relative node offsets.
        var measured = new GroupMetrics[groupCount];
        for (int l = 0; l < layers.size(); l++) {
            for (int g : layers.get(l)) {
                measured[g] = measureGroup(g, scc, collapsedCycles, nodeSizes, dir, cycleRoles, graph.root());
            }
        }

        // 7. Assign coordinates (parent-aligned PAVA for normal graphs; tiled strips for huge graphs).
        var groups = new ArrayList<Group>(visible.size());
        var boxes = new ArrayList<Box>(n);
        if (tiled) {
            placeTiled(layers, measured, scc, collapsedCycles, dir, groups, boxes);
        } else {
            placeAligned(layers, depth, measured, scc, collapsedCycles, dir, groups, boxes);
        }

        int[] layerOf = new int[n];
        Arrays.fill(layerOf, -1);
        for (int node = 0; node < n; node++) {
            int g = scc.groupOf[node];
            if (visible.contains(g)) layerOf[node] = depth[g];
        }
        return new Drawing(List.copyOf(groups), List.copyOf(boxes), scc.groupOf,
                matches == null ? Set.of() : Set.copyOf(matches), dir, Map.copyOf(foldedCounts), layerOf);
    }

    private record SccData(List<List<Integer>> members, int[] groupOf, boolean[] cyclic,
            List<List<Integer>> parents, List<List<Integer>> children,
            List<List<Integer>> provenChildren) {}

    private static SccData analyzeScc(AelisPlanGraph graph) {
        int n = graph.keys().size();
        var forward = adjacency(n);
        var reverse = adjacency(n);
        for (var edge : graph.edges()) {
            if (edge.alternative()) continue; // Alternatives must not manufacture a proven cycle.
            forward.get(edge.consumer()).add(edge.input());
            reverse.get(edge.input()).add(edge.consumer());
        }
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
                if (frame[1] == next.size()) { order.add(frame[0]); stack.pop(); }
                else {
                    int child = next.get(frame[1]++);
                    if (!seen[child]) { seen[child] = true; stack.push(new int[] {child, 0}); }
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
                    if (groupOf[parent] < 0) { groupOf[parent] = id; stack.push(parent); }
                }
            }
            group.sort(Integer::compareTo);
            members.add(List.copyOf(group));
        }
        int m = members.size();
        var parentSets = new ArrayList<LinkedHashSet<Integer>>(m);
        var childSets = new ArrayList<LinkedHashSet<Integer>>(m);
        var provenChildSets = new ArrayList<LinkedHashSet<Integer>>(m);
        for (int i = 0; i < m; i++) {
            parentSets.add(new LinkedHashSet<>());
            childSets.add(new LinkedHashSet<>());
            provenChildSets.add(new LinkedHashSet<>());
        }
        var cyclic = new boolean[m];
        for (int i = 0; i < m; i++) cyclic[i] = members.get(i).size() > 1;
        for (var edge : graph.edges()) {
            int from = groupOf[edge.consumer()], to = groupOf[edge.input()];
            if (from != to) {
                parentSets.get(to).add(from);
                childSets.get(from).add(to);
                if (!edge.alternative()) provenChildSets.get(from).add(to);
            } else if (!edge.alternative() && edge.consumer() == edge.input()) {
                cyclic[from] = true;
            }
        }
        var parents = new ArrayList<List<Integer>>(m);
        var children = new ArrayList<List<Integer>>(m);
        var provenChildren = new ArrayList<List<Integer>>(m);
        for (int i = 0; i < m; i++) {
            parents.add(List.copyOf(parentSets.get(i)));
            children.add(List.copyOf(childSets.get(i)));
            provenChildren.add(List.copyOf(provenChildSets.get(i)));
        }
        return new SccData(members, groupOf, cyclic, parents, children, provenChildren);
    }

    private static Set<Integer> computeBaseVisible(int n, int groupCount, SccData scc, Set<Integer> matches) {
        var visible = new HashSet<Integer>();
        if (matches == null) {
            for (int i = 0; i < groupCount; i++) visible.add(i);
            return visible;
        }
        var pending = new ArrayDeque<Integer>();
        for (int node : matches) {
            if (node >= 0 && node < n && visible.add(scc.groupOf[node])) pending.add(scc.groupOf[node]);
        }
        while (!pending.isEmpty()) {
            for (int child : scc.children.get(pending.remove())) if (visible.add(child)) pending.add(child);
        }
        pending.addAll(visible);
        while (!pending.isEmpty()) {
            for (int parent : scc.parents.get(pending.remove())) if (visible.add(parent)) pending.add(parent);
        }
        return visible;
    }

    private static void pruneSatisfiedSubtrees(Set<Integer> baseVisible, int rootGroup, SccData scc,
            Set<Integer> matches, Set<Integer> satisfiedNodes) {
        var protectedGroups = new HashSet<Integer>();
        protectedGroups.add(rootGroup);
        if (matches != null) {
            for (int node : matches) {
                if (node >= 0 && node < scc.groupOf.length) protectedGroups.add(scc.groupOf[node]);
            }
        }
        // Only prune a group when every member is satisfied AND all of its visible children are pruned.
        var groupSatisfied = new HashMap<Integer, Boolean>();
        var remainingChildren = new HashMap<Integer, Integer>();
        var queue = new ArrayDeque<Integer>();
        for (int g : baseVisible) {
            boolean allSat = !protectedGroups.contains(g);
            if (allSat) {
                for (int node : scc.members.get(g)) {
                    if (!satisfiedNodes.contains(node)) { allSat = false; break; }
                }
            }
            groupSatisfied.put(g, allSat);
            int childCount = 0;
            for (int c : scc.children.get(g)) if (baseVisible.contains(c)) childCount++;
            remainingChildren.put(g, childCount);
            if (allSat && childCount == 0) queue.add(g);
        }
        while (!queue.isEmpty()) {
            int g = queue.remove();
            if (!baseVisible.remove(g)) continue;
            for (int p : scc.parents.get(g)) {
                if (!baseVisible.contains(p)) continue;
                int left = remainingChildren.merge(p, -1, Integer::sum);
                if (left == 0 && Boolean.TRUE.equals(groupSatisfied.get(p))) queue.add(p);
            }
        }
    }

    private static int[] computeLongestPathLayers(int groupCount, int rootGroup, Set<Integer> visible, SccData scc) {
        int[] depth = new int[groupCount];
        Arrays.fill(depth, -1);
        if (visible.isEmpty()) return depth;

        // First find groups reachable from root along proven DAG edges.
        var reachable = new HashSet<Integer>();
        if (visible.contains(rootGroup)) {
            var q = new ArrayDeque<Integer>();
            reachable.add(rootGroup);
            q.add(rootGroup);
            while (!q.isEmpty()) {
                int g = q.remove();
                for (int child : scc.provenChildren.get(g)) {
                    if (visible.contains(child) && reachable.add(child)) q.add(child);
                }
            }
            int[] indegree = new int[groupCount];
            for (int g : reachable) {
                for (int child : scc.provenChildren.get(g)) {
                    if (reachable.contains(child)) indegree[child]++;
                }
            }
            depth[rootGroup] = 0;
            q.add(rootGroup);
            while (!q.isEmpty()) {
                int g = q.remove();
                int nextDepth = depth[g] + 1;
                for (int child : scc.provenChildren.get(g)) {
                    if (!reachable.contains(child)) continue;
                    if (nextDepth > depth[child]) depth[child] = nextDepth;
                    if (--indegree[child] == 0) q.add(child);
                }
            }
        }

        // Assign remaining visible groups (e.g. reached only via alternative edges) via BFS from already layered nodes.
        var bfs = new ArrayDeque<Integer>();
        for (int g : visible) if (depth[g] >= 0) bfs.add(g);
        while (!bfs.isEmpty()) {
            int g = bfs.remove();
            for (int child : scc.children.get(g)) {
                if (visible.contains(child) && depth[child] < 0) {
                    depth[child] = depth[g] + 1;
                    bfs.add(child);
                }
            }
        }
        // Any still-unreached visible groups (disconnected from root) go to a final layer or layer 0.
        int fallback = 0;
        for (int g : visible) if (depth[g] >= 0) fallback = Math.max(fallback, depth[g] + 1);
        for (int g : visible) if (depth[g] < 0) depth[g] = fallback;
        return depth;
    }

    private static List<Integer> dfsPreorder(int groupCount, int rootGroup, Set<Integer> visible, SccData scc) {
        var result = new ArrayList<Integer>(visible.size());
        var seen = new boolean[groupCount];
        var roots = new ArrayList<Integer>();
        if (visible.contains(rootGroup)) roots.add(rootGroup);
        var rest = new ArrayList<>(visible);
        rest.sort(Comparator.comparingInt(g -> scc.members.get(g).get(0)));
        roots.addAll(rest);

        for (int start : roots) {
            if (seen[start]) continue;
            var stack = new ArrayDeque<int[]>();
            seen[start] = true;
            result.add(start);
            stack.push(new int[] {start, 0});
            while (!stack.isEmpty()) {
                var frame = stack.peek();
                var kids = scc.children.get(frame[0]);
                if (frame[1] == kids.size()) {
                    stack.pop();
                } else {
                    int child = kids.get(frame[1]++);
                    if (visible.contains(child) && !seen[child]) {
                        seen[child] = true;
                        result.add(child);
                        stack.push(new int[] {child, 0});
                    }
                }
            }
        }
        return result;
    }

    private static void reduceCrossings(List<List<Integer>> layers, int[] depth, SccData scc,
            int groupCount, int sweeps) {
        int[] rank = new int[groupCount];
        double[] weight = new double[groupCount];
        for (var layer : layers) {
            for (int i = 0; i < layer.size(); i++) rank[layer.get(i)] = i;
        }
        for (int sweep = 0; sweep < sweeps; sweep++) {
            // Top-down pass: order layer by average parent rank.
            for (int l = 1; l < layers.size(); l++) {
                var layer = layers.get(l);
                if (layer.size() <= 1) continue;
                for (int i = 0; i < layer.size(); i++) {
                    int g = layer.get(i);
                    double sum = 0;
                    double wSum = 0;
                    for (int p : scc.parents.get(g)) {
                        int pl = depth[p];
                        if (pl >= 0 && pl < l) {
                            double w = 1.0 / (l - pl);
                            sum += rank[p] * w;
                            wSum += w;
                        }
                    }
                    weight[g] = wSum > 0 ? sum / wSum : i;
                }
                layer.sort(Comparator.comparingDouble((Integer g) -> weight[g])
                        .thenComparingInt(g -> rank[g]));
                for (int i = 0; i < layer.size(); i++) rank[layer.get(i)] = i;
            }
            if (sweeps == 1) break;
            // Bottom-up pass: order layer by average child rank.
            for (int l = layers.size() - 2; l >= 0; l--) {
                var layer = layers.get(l);
                if (layer.size() <= 1) continue;
                for (int i = 0; i < layer.size(); i++) {
                    int g = layer.get(i);
                    double sum = 0;
                    double wSum = 0;
                    for (int c : scc.children.get(g)) {
                        int cl = depth[c];
                        if (cl > l) {
                            double w = 1.0 / (cl - l);
                            sum += rank[c] * w;
                            wSum += w;
                        }
                    }
                    weight[g] = wSum > 0 ? sum / wSum : i;
                }
                layer.sort(Comparator.comparingDouble((Integer g) -> weight[g])
                        .thenComparingInt(g -> rank[g]));
                for (int i = 0; i < layer.size(); i++) rank[layer.get(i)] = i;
            }
        }
    }

    private record RelativeBox(int node, double dx, double dy, int width, int height) {}
    private record GroupMetrics(int groupId, double width, double height, List<RelativeBox> boxes) {}

    private static final int MAX_CYCLE_COLS = 4;
    private static final double CYCLE_COL_GAP = 34;
    private static final double CYCLE_CARRIER_GAP = 18;
    private static final double CYCLE_CARRIER_STACK_GAP = 5;
    private static final double CYCLE_ROW_GAP = 14;

    private static GroupMetrics measureGroup(int groupId, SccData scc, Set<Integer> collapsedCycles,
            NodeSize[] nodeSizes, Orientation orientation, AelisGraphCycleRoles cycleRoles, int rootNode) {
        var nodes = scc.members.get(groupId);
        boolean isCycle = scc.cyclic[groupId];
        boolean folded = isCycle && collapsedCycles.contains(nodes.get(0));
        int inset = CYCLE_SIDE_INSET;

        if (isCycle && !folded && cycleRoles != null && !cycleRoles.isEmpty() && nodes.size() >= 2) {
            return measureRoleTieredCycle(groupId, nodes, nodeSizes, cycleRoles, rootNode, inset);
        }

        boolean pair = orientation == Orientation.VERTICAL && nodes.size() == 2 && !folded;
        var rel = new ArrayList<RelativeBox>(folded ? 0 : nodes.size());
        double w = 0, h = isCycle ? 22 : 0;
        if (pair) {
            var a = nodeSizes[nodes.get(0)];
            var b = nodeSizes[nodes.get(nodes.size() - 1)];
            w = a.width() + b.width() + 48 + 2 * inset;
            h = 27 + Math.max(a.height(), b.height());
            rel.add(new RelativeBox(nodes.get(0), inset, 19, a.width(), a.height()));
            rel.add(new RelativeBox(nodes.get(nodes.size() - 1), w - b.width() - inset, 19, b.width(), b.height()));
        } else {
            double nodeY = isCycle ? 19 : 0;
            for (int node : nodes) {
                var size = nodeSizes[node];
                w = Math.max(w, size.width());
                h += size.height() + (isCycle ? 5.0 : 0.0);
                if (!folded) rel.add(new RelativeBox(node, isCycle ? inset : 0, nodeY, size.width(), size.height()));
                nodeY += size.height() + 5.0;
            }
            if (isCycle) w += 2 * inset;
            if (folded) h = 20;
        }
        return new GroupMetrics(groupId, w, h, List.copyOf(rel));
    }

    /**
     * Compact 2-tier cyclic layout (Scheme B): main catalytic recipe nodes sit horizontally side by
     * side on the top tier, while slim intermediate carrier nodes sit directly beneath their paired
     * main node with a tight vertical loop gap.
     */
    private static GroupMetrics measureRoleTieredCycle(int groupId, List<Integer> nodes,
            NodeSize[] nodeSizes, AelisGraphCycleRoles cycleRoles, int rootNode, int inset) {
        var mains = new ArrayList<Integer>();
        var carriersByMain = new HashMap<Integer, List<Integer>>();
        for (int node : nodes) {
            if (!cycleRoles.isIntermediate(node)) {
                mains.add(node);
            }
        }
        if (mains.isEmpty()) mains.addAll(nodes);
        mains.sort(Comparator
                .<Integer>comparingInt(u -> {
                    var r = cycleRoles.role(u);
                    if (u == rootNode) return 0;
                    if (r != null && r.deliversExternally()) return 1;
                    if (r != null && r.catalyst()) return 2;
                    return 3;
                })
                .thenComparingInt(Integer::intValue));

        int fallbackMain = mains.get(0);
        var mainSet = new HashSet<>(mains);
        for (int node : nodes) {
            if (!cycleRoles.isIntermediate(node)) continue;
            int parent = cycleRoles.carrierParent(node);
            if (!mainSet.contains(parent)) parent = fallbackMain;
            carriersByMain.computeIfAbsent(parent, k -> new ArrayList<>()).add(node);
        }

        var rel = new ArrayList<RelativeBox>(nodes.size());
        double curY = 19.0;
        double maxRowW = 0.0;
        for (int rowStart = 0; rowStart < mains.size(); rowStart += MAX_CYCLE_COLS) {
            int rowEnd = Math.min(mains.size(), rowStart + MAX_CYCLE_COLS);
            int cols = rowEnd - rowStart;
            double[] colW = new double[cols];
            double[] colH = new double[cols];
            double rowMainH = 0.0;
            for (int c = 0; c < cols; c++) {
                int m = mains.get(rowStart + c);
                var ms = nodeSizes[m];
                double cw = ms.width();
                rowMainH = Math.max(rowMainH, ms.height());
                var carriers = carriersByMain.get(m);
                if (carriers != null) {
                    for (int carrier : carriers) {
                        cw = Math.max(cw, nodeSizes[carrier].width());
                    }
                }
                colW[c] = cw;
            }
            double rowH = rowMainH;
            double x = inset;
            for (int c = 0; c < cols; c++) {
                int m = mains.get(rowStart + c);
                var ms = nodeSizes[m];
                double mx = x + Math.floor((colW[c] - ms.width()) / 2.0);
                rel.add(new RelativeBox(m, mx, curY, ms.width(), ms.height()));
                double ch = ms.height();
                var carriers = carriersByMain.get(m);
                if (carriers != null && !carriers.isEmpty()) {
                    double cy = curY + rowMainH + CYCLE_CARRIER_GAP;
                    for (int idx = 0; idx < carriers.size(); idx++) {
                        int carrier = carriers.get(idx);
                        var cs = nodeSizes[carrier];
                        double cx = x + Math.floor((colW[c] - cs.width()) / 2.0);
                        rel.add(new RelativeBox(carrier, cx, cy, cs.width(), cs.height()));
                        cy += cs.height();
                        ch = cy - curY;
                        if (idx + 1 < carriers.size()) cy += CYCLE_CARRIER_STACK_GAP;
                    }
                }
                colH[c] = ch;
                rowH = Math.max(rowH, ch);
                x += colW[c] + (c + 1 < cols ? CYCLE_COL_GAP : 0.0);
            }
            maxRowW = Math.max(maxRowW, x - inset);
            curY += rowH + (rowEnd < mains.size() ? CYCLE_ROW_GAP : 0.0);
        }
        double totalW = maxRowW + 2.0 * inset;
        double totalH = curY + 8.0;
        return new GroupMetrics(groupId, totalW, totalH, List.copyOf(rel));
    }

    private static void placeAligned(List<List<Integer>> layers, int[] depth, GroupMetrics[] measured,
            SccData scc, Set<Integer> collapsedCycles, Orientation dir, List<Group> groups, List<Box> boxes) {
        boolean horizontal = dir == Orientation.HORIZONTAL;
        double peerGap = horizontal ? PEER_GAP_HORIZONTAL : PEER_GAP_VERTICAL;
        int groupCount = measured.length;

        // Primary axis (layer progression): Y for vertical, X for horizontal.
        double[] layerPrimary = new double[layers.size()];
        double cursor = 0;
        for (int l = 0; l < layers.size(); l++) {
            var layer = layers.get(l);
            layerPrimary[l] = cursor;
            double maxPrimary = 0;
            int crossEdges = 0;
            for (int g : layer) {
                var m = measured[g];
                maxPrimary = Math.max(maxPrimary, horizontal ? m.width() : m.height());
                for (int c : scc.children.get(g)) {
                    if (depth[c] > l) crossEdges++;
                }
            }
            double gap = horizontal
                    ? net.minecraft.util.Mth.clamp(48 + Math.min(crossEdges, 10) * 3.0, 48, 84)
                    : net.minecraft.util.Mth.clamp(44 + Math.min(crossEdges, 10) * 3.0, 44, 76);
            cursor += maxPrimary + gap;
        }

        // Secondary axis (within-layer coordinates): X for vertical, Y for horizontal.
        double[] secondaryStart = new double[groupCount];
        double[] secondaryCenter = new double[groupCount];
        boolean[] placed = new boolean[groupCount];

        // Pass 1: Top-down PAVA placement aligned under parents.
        for (int l = 0; l < layers.size(); l++) {
            var layer = layers.get(l);
            if (layer.isEmpty()) continue;
            int k = layer.size();
            double[] spans = new double[k];
            double[] targets = new double[k];
            boolean anyParent = false;
            for (int i = 0; i < k; i++) {
                int g = layer.get(i);
                var m = measured[g];
                spans[i] = horizontal ? m.height() : m.width();
                double sum = 0;
                double wSum = 0;
                for (int p : scc.parents.get(g)) {
                    if (placed[p] && depth[p] < l) {
                        double w = 1.0 / (l - depth[p]);
                        sum += secondaryCenter[p] * w;
                        wSum += w;
                    }
                }
                if (wSum > 0) {
                    targets[i] = sum / wSum;
                    anyParent = true;
                } else {
                    targets[i] = Double.NaN;
                }
            }
            if (!anyParent) {
                double total = -peerGap;
                for (double s : spans) total += s + peerGap;
                double pos = -total / 2.0;
                for (int i = 0; i < k; i++) {
                    targets[i] = pos + spans[i] / 2.0;
                    pos += spans[i] + peerGap;
                }
            } else {
                fillMissingTargets(targets, spans, peerGap);
            }
            double[] starts = packPava(spans, targets, peerGap);
            for (int i = 0; i < k; i++) {
                int g = layer.get(i);
                secondaryStart[g] = starts[i];
                secondaryCenter[g] = starts[i] + spans[i] / 2.0;
                placed[g] = true;
            }
        }

        // Pass 2: One gentle bottom-up pass so parents center nicely over their children clusters.
        for (int l = layers.size() - 2; l >= 0; l--) {
            var layer = layers.get(l);
            if (layer.isEmpty()) continue;
            int k = layer.size();
            double[] spans = new double[k];
            double[] targets = new double[k];
            for (int i = 0; i < k; i++) {
                int g = layer.get(i);
                var m = measured[g];
                spans[i] = horizontal ? m.height() : m.width();
                double sum = 0;
                double wSum = 0;
                for (int c : scc.children.get(g)) {
                    if (placed[c] && depth[c] > l) {
                        double w = 1.0 / (depth[c] - l);
                        sum += secondaryCenter[c] * w;
                        wSum += w;
                    }
                }
                targets[i] = wSum > 0 ? sum / wSum : secondaryCenter[g];
            }
            double[] starts = packPava(spans, targets, peerGap);
            for (int i = 0; i < k; i++) {
                int g = layer.get(i);
                secondaryStart[g] = starts[i];
                secondaryCenter[g] = starts[i] + spans[i] / 2.0;
            }
        }

        // Emit final Groups and Boxes.
        for (int l = 0; l < layers.size(); l++) {
            for (int g : layers.get(l)) {
                var m = measured[g];
                double x = horizontal ? layerPrimary[l] : secondaryStart[g];
                double y = horizontal ? secondaryStart[g] : layerPrimary[l];
                emitGroup(g, x, y, m, scc, collapsedCycles, groups, boxes);
            }
        }
    }

    private static void fillMissingTargets(double[] targets, double[] spans, double gap) {
        int k = targets.length;
        int firstKnown = -1;
        for (int i = 0; i < k; i++) {
            if (!Double.isNaN(targets[i])) { firstKnown = i; break; }
        }
        if (firstKnown < 0) return;
        for (int i = firstKnown - 1; i >= 0; i--) {
            targets[i] = targets[i + 1] - (spans[i + 1] + spans[i]) / 2.0 - gap;
        }
        int lastKnown = firstKnown;
        for (int i = firstKnown + 1; i < k; i++) {
            if (!Double.isNaN(targets[i])) {
                if (i > lastKnown + 1) {
                    int steps = i - lastKnown;
                    for (int j = lastKnown + 1; j < i; j++) {
                        double frac = (double) (j - lastKnown) / steps;
                        targets[j] = targets[lastKnown] + (targets[i] - targets[lastKnown]) * frac;
                    }
                }
                lastKnown = i;
            }
        }
        for (int i = lastKnown + 1; i < k; i++) {
            targets[i] = targets[i - 1] + (spans[i - 1] + spans[i]) / 2.0 + gap;
        }
    }

    /**
     * Pool Adjacent Violators (PAVA) for 1D non-overlapping placement minimizing squared deviation from desired centers.
     * Guaranteed O(k) and strictly non-overlapping with at least {@code gap} between adjacent items.
     */
    private static double[] packPava(double[] spans, double[] targets, double gap) {
        int k = spans.length;
        double[] prefixOffset = new double[k];
        for (int i = 1; i < k; i++) prefixOffset[i] = prefixOffset[i - 1] + spans[i - 1] + gap;

        int[] blockStart = new int[k];
        int[] blockEnd = new int[k];
        double[] blockDeltaSum = new double[k];
        int top = 0;

        for (int i = 0; i < k; i++) {
            double delta = targets[i] - spans[i] / 2.0 - prefixOffset[i];
            blockStart[top] = i;
            blockEnd[top] = i;
            blockDeltaSum[top] = delta;
            top++;
            while (top >= 2) {
                int a = top - 2, b = top - 1;
                double leftA = blockDeltaSum[a] / (blockEnd[a] - blockStart[a] + 1) + prefixOffset[blockStart[a]];
                double rightA = leftA + (prefixOffset[blockEnd[a]] - prefixOffset[blockStart[a]]) + spans[blockEnd[a]];
                double leftB = blockDeltaSum[b] / (blockEnd[b] - blockStart[b] + 1) + prefixOffset[blockStart[b]];
                if (rightA + gap > leftB) {
                    blockEnd[a] = blockEnd[b];
                    blockDeltaSum[a] += blockDeltaSum[b];
                    top--;
                } else {
                    break;
                }
            }
        }

        double[] starts = new double[k];
        for (int b = 0; b < top; b++) {
            int s = blockStart[b], e = blockEnd[b];
            double base = blockDeltaSum[b] / (e - s + 1);
            for (int i = s; i <= e; i++) starts[i] = base + prefixOffset[i];
        }
        return starts;
    }

    private static void placeTiled(List<List<Integer>> layers, GroupMetrics[] measured, SccData scc,
            Set<Integer> collapsedCycles, Orientation dir, List<Group> groups, List<Box> boxes) {
        boolean horizontal = dir == Orientation.HORIZONTAL;
        double peerGap = horizontal ? PEER_GAP_HORIZONTAL : PEER_GAP_VERTICAL;
        double layerGap = horizontal ? 48 : 42;
        double limit = horizontal ? LARGE_COL_HEIGHT : LARGE_ROW_WIDTH;
        double primary = 0;

        for (var layer : layers) {
            if (layer.isEmpty()) continue;
            double secondary = 0;
            double stripPrimary = 0;
            int firstGroup = groups.size();
            int firstBox = boxes.size();
            for (int g : layer) {
                var m = measured[g];
                double spanSec = horizontal ? m.height() : m.width();
                double spanPri = horizontal ? m.width() : m.height();
                if (secondary > 0 && secondary >= limit) {
                    centerStrip(groups, boxes, firstGroup, firstBox, secondary - peerGap, horizontal);
                    primary += stripPrimary + layerGap;
                    firstGroup = groups.size();
                    firstBox = boxes.size();
                    secondary = 0;
                    stripPrimary = 0;
                }
                double x = horizontal ? primary : secondary;
                double y = horizontal ? secondary : primary;
                emitGroup(g, x, y, m, scc, collapsedCycles, groups, boxes);
                secondary += spanSec + peerGap;
                stripPrimary = Math.max(stripPrimary, spanPri);
            }
            if (firstGroup < groups.size()) {
                centerStrip(groups, boxes, firstGroup, firstBox, secondary - peerGap, horizontal);
                primary += stripPrimary + layerGap;
            }
        }
    }

    private static void emitGroup(int groupId, double x, double y, GroupMetrics m, SccData scc,
            Set<Integer> collapsedCycles, List<Group> groups, List<Box> boxes) {
        var nodes = scc.members.get(groupId);
        boolean folded = scc.cyclic[groupId] && collapsedCycles.contains(nodes.get(0));
        groups.add(new Group(nodes.get(0), nodes, scc.cyclic[groupId], folded, x, y, m.width(), m.height()));
        for (var rel : m.boxes()) {
            boxes.add(new Box(rel.node(), x + rel.dx(), y + rel.dy(), rel.width(), rel.height()));
        }
    }

    private static void centerStrip(List<Group> groups, List<Box> boxes, int firstGroup, int firstBox,
            double span, boolean horizontal) {
        double shift = span / 2;
        for (int i = firstGroup; i < groups.size(); i++) {
            var g = groups.get(i);
            groups.set(i, new Group(g.id(), g.nodes(), g.cyclic(), g.collapsed(),
                    horizontal ? g.x() : g.x() - shift, horizontal ? g.y() - shift : g.y(), g.width(), g.height()));
        }
        for (int i = firstBox; i < boxes.size(); i++) {
            var b = boxes.get(i);
            boxes.set(i, new Box(b.node(), horizontal ? b.x() : b.x() - shift,
                    horizontal ? b.y() - shift : b.y(), b.width(), b.height()));
        }
    }

    /** Legacy deterministic left-aligned layout retained for public API compatibility and existing tests. */
    private static Drawing buildLegacy(AelisPlanGraph graph, Set<Integer> matches, Set<Integer> collapsed,
            Map<Integer, NodeSize> sizes, boolean centered) {
        int n = graph.keys().size();
        var nodeSizes = new NodeSize[n];
        boolean tiled = centered && n >= LARGE_GRAPH;
        NodeSize defaultSize = tiled ? LARGE_SIZE : DEFAULT_SIZE;
        for (int node = 0; node < n; node++) nodeSizes[node] = sizes.getOrDefault(node, defaultSize);
        var scc = analyzeScc(graph);
        var visible = computeBaseVisible(n, scc.members.size(), scc, matches);
        int[] depth = new int[scc.members.size()];
        Arrays.fill(depth, -1);
        var pending = new ArrayDeque<Integer>();
        if (n > 0) { depth[scc.groupOf[graph.root()]] = 0; pending.add(scc.groupOf[graph.root()]); }
        while (!pending.isEmpty()) {
            int group = pending.remove();
            for (int child : scc.children.get(group)) {
                if (depth[child] < 0) { depth[child] = depth[group] + 1; pending.add(child); }
            }
        }
        var sorted = new ArrayList<>(visible);
        sorted.sort(Comparator.<Integer>comparingInt(i -> depth[i] < 0 ? n : depth[i])
                .thenComparingInt(i -> scc.members.get(i).get(0)));
        var groups = new ArrayList<Group>();
        var boxes = new ArrayList<Box>();
        double x = 0, y = 0, rowHeight = 0;
        int previousDepth = -2;
        int firstGroup = 0, firstBox = 0;
        int cycleInset = centered ? CYCLE_SIDE_INSET : 6;
        for (int id : sorted) {
            int layer = depth[id] < 0 ? n : depth[id];
            if (layer != previousDepth || tiled && x >= LARGE_ROW_WIDTH) {
                if (previousDepth != -2) {
                    if (centered) centerStrip(groups, boxes, firstGroup, firstBox, x - 18, false);
                    y += rowHeight + (centered ? 42 : 24);
                }
                firstGroup = groups.size();
                firstBox = boxes.size();
                x = 0;
                rowHeight = 0;
                previousDepth = layer;
            }
            var nodes = scc.members.get(id);
            boolean folded = scc.cyclic[id] && collapsed.contains(nodes.get(0));
            boolean pair = centered && nodes.size() == 2 && !folded;
            double w = 0, h = scc.cyclic[id] ? 22 : 0;
            if (pair) {
                var a = nodeSizes[nodes.get(0)];
                var b = nodeSizes[nodes.get(nodes.size() - 1)];
                w = a.width() + b.width() + 48 + 2 * cycleInset;
                h = 27 + Math.max(a.height(), b.height());
                boxes.add(new Box(nodes.get(0), x + cycleInset, y + 19, a.width(), a.height()));
                boxes.add(new Box(nodes.get(nodes.size() - 1), x + w - b.width() - cycleInset, y + 19, b.width(), b.height()));
            } else {
                double nodeY = y + (scc.cyclic[id] ? 19 : 0);
                for (int node : nodes) {
                    var size = nodeSizes[node];
                    w = Math.max(w, size.width());
                    h += size.height() + (scc.cyclic[id] ? 5.0 : 0.0);
                    if (!folded) boxes.add(new Box(node, x + (scc.cyclic[id] ? cycleInset : 0), nodeY, size.width(), size.height()));
                    nodeY += size.height() + 5.0;
                }
                if (scc.cyclic[id]) w += 2 * cycleInset;
                if (folded) h = 20;
            }
            groups.add(new Group(nodes.get(0), nodes, scc.cyclic[id], folded, x, y, w, h));
            x += w + 18;
            rowHeight = Math.max(rowHeight, h);
        }
        if (centered && !groups.isEmpty()) centerStrip(groups, boxes, firstGroup, firstBox, x - 18, false);
        return new Drawing(List.copyOf(groups), List.copyOf(boxes), scc.groupOf,
                matches == null ? Set.of() : Set.copyOf(matches));
    }

    private static List<List<Integer>> adjacency(int n) {
        var result = new ArrayList<List<Integer>>(n);
        for (int i = 0; i < n; i++) result.add(new ArrayList<>());
        return result;
    }
}
