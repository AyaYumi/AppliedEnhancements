package com.appliedenhancements.client.plan;

import com.appliedenhancements.plan.AelisPlanGraph;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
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
    public record Drawing(List<Group> groups, List<Box> boxes, int[] groupOf, Set<Integer> matches) {}

    private static final NodeSize DEFAULT_SIZE = new NodeSize(NODE_WIDTH, NODE_HEIGHT);

    private AelisGraphLayout() {}

    public static Drawing build(AelisPlanGraph graph, Set<Integer> matches, Set<Integer> collapsed) {
        return build(graph, matches, collapsed, Map.of());
    }

    public static Drawing build(AelisPlanGraph graph, Set<Integer> matches, Set<Integer> collapsed,
            Map<Integer, NodeSize> sizes) {
        return build(graph, matches, collapsed, sizes, false);
    }

    static Drawing buildCentered(AelisPlanGraph graph, Set<Integer> matches, Set<Integer> collapsed,
            Map<Integer, NodeSize> sizes) {
        return build(graph, matches, collapsed, sizes, true);
    }

    private static Drawing build(AelisPlanGraph graph, Set<Integer> matches, Set<Integer> collapsed,
            Map<Integer, NodeSize> sizes, boolean centered) {
        int n = graph.keys().size();
        var nodeSizes = new NodeSize[n];
        boolean tiled = centered && n >= LARGE_GRAPH;
        NodeSize defaultSize = tiled ? LARGE_SIZE : DEFAULT_SIZE;
        for (int node = 0; node < n; node++) nodeSizes[node] = sizes.getOrDefault(node, defaultSize);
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
        // Preserve paths to a match and keep whole cyclic groups intact.
        var visible = new HashSet<Integer>();
        var parents = adjacency(members.size());
        var children = adjacency(members.size());
        var cyclic = new boolean[members.size()];
        for (int i = 0; i < members.size(); i++) cyclic[i] = members.get(i).size() > 1;
        for (var edge : graph.edges()) {
            int from = groupOf[edge.consumer()], to = groupOf[edge.input()];
            if (from != to) { parents.get(to).add(from); children.get(from).add(to); }
            else if (!edge.alternative() && edge.consumer() == edge.input()) cyclic[from] = true;
        }
        var pending = new ArrayDeque<Integer>();
        // Keep matched nodes' own ingredient branches, then retain the upstream route to the final output.
        if (matches == null) {
            for (int i = 0; i < members.size(); i++) visible.add(i);
        } else {
            for (int node : matches) {
                if (node >= 0 && node < n && visible.add(groupOf[node])) pending.add(groupOf[node]);
            }
            while (!pending.isEmpty()) {
                for (int child : children.get(pending.remove())) if (visible.add(child)) pending.add(child);
            }
            pending.addAll(visible);
            while (!pending.isEmpty()) {
                for (int parent : parents.get(pending.remove())) if (visible.add(parent)) pending.add(parent);
            }
        }
        int[] depth = new int[members.size()];
        Arrays.fill(depth, -1);
        if (n > 0) { depth[groupOf[graph.root()]] = 0; pending.add(groupOf[graph.root()]); }
        while (!pending.isEmpty()) {
            int group = pending.remove();
            for (int child : children.get(group)) {
                if (depth[child] < 0) { depth[child] = depth[group] + 1; pending.add(child); }
            }
        }
        var sorted = new ArrayList<>(visible);
        sorted.sort(Comparator.<Integer>comparingInt(i -> depth[i] < 0 ? n : depth[i])
                .thenComparingInt(i -> members.get(i).get(0)));
        var groups = new ArrayList<Group>();
        var boxes = new ArrayList<Box>();
        double x = 0, y = 0, rowHeight = 0;
        int previousDepth = -2;
        int firstGroup = 0, firstBox = 0;
        int cycleInset = centered ? CYCLE_SIDE_INSET : 6;
        for (int id : sorted) {
            int layer = depth[id] < 0 ? n : depth[id];
            // Keep wide layers readable in Fit. SCCs stay together; only whole groups wrap.
            if (layer != previousDepth || tiled && x >= LARGE_ROW_WIDTH) {
                if (previousDepth != -2) {
                    if (centered) centerRow(groups, boxes, firstGroup, firstBox, x - 18);
                    y += rowHeight + (centered ? 42 : 24);
                }
                firstGroup = groups.size();
                firstBox = boxes.size();
                x = 0;
                rowHeight = 0;
                previousDepth = layer;
            }
            var nodes = members.get(id);
            boolean folded = cyclic[id] && collapsed.contains(nodes.get(0));
            boolean pair = centered && nodes.size() == 2 && !folded;
            double w = 0, h = cyclic[id] ? 22 : 0;
            if (pair) {
                var a = nodeSizes[nodes.get(0)];
                var b = nodeSizes[nodes.get(nodes.size() - 1)];
                w = a.width() + b.width() + 48 + 2 * cycleInset;
                h = 27 + Math.max(a.height(), b.height());
                boxes.add(new Box(nodes.get(0), x + cycleInset, y + 19, a.width(), a.height()));
                boxes.add(new Box(nodes.get(nodes.size() - 1), x + w - b.width() - cycleInset, y + 19, b.width(), b.height()));
            } else {
                double nodeY = y + (cyclic[id] ? 19 : 0);
                for (int node : nodes) {
                    var size = nodeSizes[node];
                    w = Math.max(w, size.width());
                    h += size.height() + (cyclic[id] ? 5.0 : 0.0);
                    if (!folded) boxes.add(new Box(node, x + (cyclic[id] ? cycleInset : 0), nodeY, size.width(), size.height()));
                    nodeY += size.height() + 5.0;
                }
                if (cyclic[id]) w += 2 * cycleInset;
                if (folded) h = 20;
            }
            groups.add(new Group(nodes.get(0), nodes, cyclic[id], folded, x, y, w, h));
            x += w + 18;
            rowHeight = Math.max(rowHeight, h);
        }
        if (centered && !groups.isEmpty()) centerRow(groups, boxes, firstGroup, firstBox, x - 18);
        return new Drawing(List.copyOf(groups), List.copyOf(boxes), groupOf, matches == null ? Set.of() : Set.copyOf(matches));
    }

    private static void centerRow(List<Group> groups, List<Box> boxes, int firstGroup, int firstBox, double width) {
        double shift = width / 2;
        for (int i = firstGroup; i < groups.size(); i++) {
            var g = groups.get(i);
            groups.set(i, new Group(g.id(), g.nodes(), g.cyclic(), g.collapsed(), g.x() - shift, g.y(), g.width(), g.height()));
        }
        for (int i = firstBox; i < boxes.size(); i++) {
            var b = boxes.get(i);
            boxes.set(i, new Box(b.node(), b.x() - shift, b.y(), b.width(), b.height()));
        }
    }

    private static List<List<Integer>> adjacency(int n) {
        var result = new ArrayList<List<Integer>>(n);
        for (int i = 0; i < n; i++) result.add(new ArrayList<>());
        return result;
    }
}
