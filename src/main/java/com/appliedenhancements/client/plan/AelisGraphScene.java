package com.appliedenhancements.client.plan;

import com.appliedenhancements.client.plan.AelisGraphInteraction.Bounds;
import com.appliedenhancements.client.plan.AelisGraphLayout.Box;
import com.appliedenhancements.client.plan.AelisGraphLayout.Drawing;
import com.appliedenhancements.client.plan.AelisGraphLayout.Group;
import com.appliedenhancements.plan.AelisPlanGraph;
import com.appliedenhancements.plan.AelisPlanGraph.Edge;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntPredicate;

/** Compiled snapshot of a layout and its client-local positions, owned by the client thread. */
final class AelisGraphScene {
    record Cycle(Group group, Bounds bounds) {
        boolean headerContains(double y) {
            return group.collapsed() || y < bounds.y() + 17;
        }
    }

    record Wire(int from, int to, boolean internal, boolean alternative) {}

    sealed interface Mark permits Segment, Arrow {
        Wire wire();
        Bounds bounds();
    }

    /** Inclusive endpoints, already normalized along the varying axis. */
    record Segment(Wire wire, boolean horizontal, int fixed, int start, int end) implements Mark {
        @Override
        public Bounds bounds() {
            int span = end - start + 1;
            return horizontal ? new Bounds(start, fixed, span, 1) : new Bounds(fixed, start, 1, span);
        }
    }

    static final class Arrow implements Mark {
        static final int DOTS = 7;
        private final Wire wire;
        private final long[] dots = new long[DOTS];
        private final Bounds bounds;

        Arrow(Wire wire, int x, int y, int dx, int dy) {
            this.wire = wire;
            dots[0] = point(x, y);
            for (int i = 1; i <= 3; i++) {
                dots[2 * i - 1] = point(x - dx * i + dy * i, y - dy * i + dx * i);
                dots[2 * i] = point(x - dx * i - dy * i, y - dy * i - dx * i);
            }
            bounds = new Bounds(x - 3 * Math.max(dx, Math.abs(dy)), y - 3 * Math.max(dy, Math.abs(dx)),
                    dx == 0 ? 7 : 4, dy == 0 ? 7 : 4);
        }

        @Override public Wire wire() { return wire; }
        @Override public Bounds bounds() { return bounds; }
        int x(int dot) { return (int) (dots[dot] >> 32); }
        int y(int dot) { return (int) dots[dot]; }
        private static long point(int x, int y) { return ((long) x << 32) | Integer.toUnsignedLong(y); }
    }

    private final Box[] boxes;
    private final Box[] nodesInPaintOrder;
    private final Cycle[] cycleByNode;
    private final Cycle[] cycles;
    private final Mark[] marks;
    private final double[] layers;
    private final int[] providerOffsets;
    private final List<Edge> providerEdges;
    private final SpatialIndex nodeIndex, cycleIndex, markIndex;
    private final Bounds bounds;
    private final Visible visible = new Visible();

    AelisGraphScene(AelisPlanGraph graph, Drawing drawing, AelisGraphInteraction interaction) {
        int n = graph.keys().size();
        boxes = new Box[n];
        nodesInPaintOrder = interaction.boxes(drawing).toArray(Box[]::new);
        cycleByNode = new Cycle[n];
        var endpoints = new Bounds[n];
        var nodeBounds = new Bounds[nodesInPaintOrder.length];
        for (int i = 0; i < nodesInPaintOrder.length; i++) {
            var box = nodesInPaintOrder[i];
            boxes[box.node()] = box;
            endpoints[box.node()] = nodeBounds[i] = new Bounds(box.x(), box.y(), box.width(), box.height());
        }
        var cycleList = new ArrayList<Cycle>();
        var layerYs = new double[drawing.groups().size()];
        int layerCount = 0;
        var representative = new int[n];
        Arrays.setAll(representative, i -> i);
        for (var group : drawing.groups()) {
            if (layerCount == 0 || layerYs[layerCount - 1] != group.y()) layerYs[layerCount++] = group.y();
            if (!group.cyclic()) continue;
            var cycle = cycleBounds(group, interaction);
            var frame = new Cycle(group, cycle);
            cycleList.add(frame);
            for (int node : group.nodes()) {
                cycleByNode[node] = frame;
                if (group.collapsed()) {
                    endpoints[node] = cycle;
                    representative[node] = group.id();
                }
            }
        }
        cycles = cycleList.toArray(Cycle[]::new);
        layers = Arrays.copyOf(layerYs, layerCount);

        var edges = graph.edges();
        providerOffsets = new int[n + 1];
        for (var edge : edges) providerOffsets[edge.consumer() + 1]++;
        for (int i = 1; i <= n; i++) providerOffsets[i] += providerOffsets[i - 1];
        int[] nextProvider = providerOffsets.clone();
        var providers = new Edge[edges.size()];
        var routes = new ArrayList<Mark>(edges.size() * 4);
        var routed = new LongOpenHashSet();
        int[] groupOf = drawing.groupOf();
        for (var edge : edges) {
            int from = edge.consumer(), to = edge.input();
            providers[nextProvider[from]++] = edge;
            var a = endpoints[from];
            var b = endpoints[to];
            if (a == null || b == null || a == b && boxes[from] == null) continue;
            long route = ((long) representative[from] << 32) | ((long) representative[to] << 1)
                    | (edge.alternative() ? 1 : 0);
            if (!routed.add(route)) continue;
            boolean sameGroup = groupOf[from] == groupOf[to];
            var wire = new Wire(from, to, sameGroup && !edge.alternative(), edge.alternative());
            if (wire.internal() || from == to) {
                loop(routes, wire, a, b, cycleBounds(from));
            } else {
                var cycle = cycleBounds(to);
                // Enter at the frame instead of crossing its title bar on the way to a member.
                double targetY = cycle != null && !sameGroup && a.y() + a.height() <= cycle.y() ? cycle.y() : b.y();
                link(routes, wire, a, b, targetY);
            }
        }
        providerEdges = List.of(providers);
        marks = routes.toArray(Mark[]::new);
        var cycleBounds = new Bounds[cycles.length];
        for (int i = 0; i < cycles.length; i++) cycleBounds[i] = cycles[i].bounds();
        var markBounds = new Bounds[marks.length];
        for (int i = 0; i < marks.length; i++) markBounds[i] = marks[i].bounds();
        nodeIndex = new SpatialIndex(nodeBounds);
        cycleIndex = new SpatialIndex(cycleBounds);
        markIndex = new SpatialIndex(markBounds);
        var extent = new Extent();
        extent.add(nodeIndex.bounds());
        extent.add(cycleIndex.bounds());
        extent.add(markIndex.bounds());
        bounds = extent.bounds();
    }

    Box box(int node) { return node >= 0 && node < boxes.length ? boxes[node] : null; }
    Cycle cycle(int node) { return node >= 0 && node < boxes.length ? cycleByNode[node] : null; }
    Bounds cycleBounds(int node) { var cycle = cycle(node); return cycle == null ? null : cycle.bounds(); }
    Bounds bounds() { return bounds; }

    /** Direct dependencies, including alternate providers, even when filtered or folded out of the drawing. */
    List<Edge> providerEdges(int consumer) {
        return consumer >= 0 && consumer < boxes.length
                ? providerEdges.subList(providerOffsets[consumer], providerOffsets[consumer + 1]) : List.of();
    }

    Box nodeAt(double x, double y) {
        int index = nodeIndex.lastAt(x, y, i -> true);
        return index < 0 ? null : nodesInPaintOrder[index];
    }

    /** Hits the title bar, or the entire frame for a folded cycle. */
    Group cycleAt(double x, double y) {
        int index = cycleIndex.lastAt(x, y, i -> cycles[i].headerContains(y));
        return index < 0 ? null : cycles[index].group();
    }

    Box nodeInPaintOrder(int index) { return nodesInPaintOrder[index]; }
    Cycle cycleInPaintOrder(int index) { return cycles[index]; }
    Mark markInPaintOrder(int index) { return marks[index]; }
    int layerCount() { return layers.length; }
    double layerY(int index) { return layers[index]; }
    int firstLayerAtOrBelow(double y) {
        int index = Arrays.binarySearch(layers, y);
        return index < 0 ? -index - 1 : index;
    }

    /** Reuses the candidate buffers until the viewport changes. IDs retain the original paint order. */
    Visible visible(Bounds viewport) {
        if (!viewport.equals(visible.viewport)) {
            visible.viewport = viewport;
            nodeIndex.query(viewport, visible.nodes);
            cycleIndex.query(viewport, visible.cycles);
            markIndex.query(viewport, visible.marks);
            sort(visible.nodes);
            sort(visible.cycles);
            visible.marksOrdered = false;
        }
        return visible;
    }

    static final class Visible {
        private Bounds viewport;
        final IntArrayList nodes = new IntArrayList();
        final IntArrayList cycles = new IntArrayList();
        final IntArrayList marks = new IntArrayList();
        private boolean marksOrdered;

        void orderMarks() {
            if (!marksOrdered) {
                sort(marks);
                marksOrdered = true;
            }
        }
    }

    private static void sort(IntArrayList ids) { Arrays.sort(ids.elements(), 0, ids.size()); }

    private Bounds cycleBounds(Group group, AelisGraphInteraction interaction) {
        if (group.collapsed()) return new Bounds(group.x(), group.y(), group.width(), group.height());
        // The first member is the group's ID. Probe the interaction insets once, then union only
        // members of this group, rather than using groupBounds' boxes × membership scan.
        var first = boxes[group.id()];
        if (first == null) return new Bounds(group.x(), group.y(), group.width(), group.height());
        var padded = interaction.groupBounds(group, List.of(first));
        double minX = first.x(), minY = first.y(), maxX = first.x() + first.width(), maxY = first.y() + first.height();
        for (int node : group.nodes()) {
            var box = boxes[node];
            if (box == null) continue;
            minX = Math.min(minX, box.x());
            minY = Math.min(minY, box.y());
            maxX = Math.max(maxX, box.x() + box.width());
            maxY = Math.max(maxY, box.y() + box.height());
        }
        return new Bounds(minX + (padded.x() - first.x()), minY + (padded.y() - first.y()),
                maxX - minX + (padded.width() - first.width()), maxY - minY + (padded.height() - first.height()));
    }

    private static void link(List<Mark> out, Wire wire, Bounds a, Bounds b, double targetY) {
        int x1 = pixel(a.x() + a.width() / 2), x2 = pixel(b.x() + b.width() / 2);
        int dir = targetY >= a.y() ? 1 : -1;
        int y1 = pixel(a.y() + (dir > 0 ? a.height() : 0));
        int y2 = pixel(targetY + (dir > 0 ? -2 : b.height() + 1));
        int mid = (y1 + y2) / 2;
        route(out, wire, x1, y1, x1, mid, x2, mid, x2, y2, 0, dir);
    }

    private static void loop(List<Mark> out, Wire wire, Bounds a, Bounds b, Bounds cycle) {
        int dir = a.x() < b.x() ? 1 : -1;
        int from = pixel(a.x() + (dir > 0 ? a.width() : 0));
        int to = pixel(b.x() + (dir > 0 ? -4 : b.width() + 4));
        if (a != b && (to - from) * dir >= 12) {
            double port = dir > 0 ? 1.0 / 3 : 2.0 / 3;
            int y1 = pixel(a.y() + a.height() * port);
            int y2 = pixel(b.y() + b.height() * port);
            int mid = (from + to) / 2 - dir * 2;
            route(out, wire, from, y1, mid, y1, mid, y2, to, y2, dir, 0);
            return;
        }
        boolean right = b.y() >= a.y();
        int x1 = pixel(a.x() + (right ? a.width() : -1));
        int x2 = pixel(b.x() + (right ? b.width() + 4 : -4));
        int rail = cycle == null ? (right ? Math.max(x1, x2) + 15 : Math.min(x1, x2) - 15)
                : pixel(right ? cycle.x() + cycle.width() - 6 : cycle.x() + 6);
        int y1 = pixel(a.y() + Math.min(a.height() / 2, 15));
        int y2 = pixel(b.y() + Math.min(b.height() - 4, 30));
        route(out, wire, x1, y1, rail, y1, rail, y2, x2, y2, right ? -1 : 1, 0);
    }

    private static void route(List<Mark> out, Wire wire, int x1, int y1, int x2, int y2,
            int x3, int y3, int x4, int y4, int dx, int dy) {
        // When the elbow has zero length, merge collinear solid pieces in the compiled route.
        // Alternatives restart their dash pattern at each elbow, so keep those pieces separate.
        boolean joined = !wire.alternative() && x2 == x3 && y2 == y3;
        if (joined && y1 == y2 && y2 == y4) {
            segment(out, wire, Math.min(x2, Math.min(x1, x4)), y1, Math.max(x2, Math.max(x1, x4)), y1);
        } else if (joined && x1 == x2 && x2 == x4) {
            segment(out, wire, x1, Math.min(y2, Math.min(y1, y4)), x1, Math.max(y2, Math.max(y1, y4)));
        } else {
            segment(out, wire, x1, y1, x2, y2);
            segment(out, wire, x2, y2, x3, y3);
            segment(out, wire, x3, y3, x4, y4);
        }
        out.add(new Arrow(wire, x4, y4, dx, dy));
    }

    private static void segment(List<Mark> out, Wire wire, int x1, int y1, int x2, int y2) {
        out.add(y1 == y2 ? new Segment(wire, true, y1, Math.min(x1, x2), Math.max(x1, x2))
                : new Segment(wire, false, x1, Math.min(y1, y2), Math.max(y1, y2)));
    }

    private static int pixel(double world) { return (int) Math.floor(world); }

    private static boolean intersects(Bounds a, Bounds b) {
        return a.x() < b.x() + b.width() && a.x() + a.width() > b.x()
                && a.y() < b.y() + b.height() && a.y() + a.height() > b.y();
    }

    private static final class Extent {
        double left = Double.POSITIVE_INFINITY, top = Double.POSITIVE_INFINITY;
        double right = Double.NEGATIVE_INFINITY, bottom = Double.NEGATIVE_INFINITY;

        void add(Bounds b) {
            if (b == null) return;
            left = Math.min(left, b.x());
            top = Math.min(top, b.y());
            right = Math.max(right, b.x() + b.width());
            bottom = Math.max(bottom, b.y() + b.height());
        }

        Bounds bounds() {
            return left <= right ? new Bounds(left, top, right - left, bottom - top) : new Bounds(0, 0, 0, 0);
        }
    }

    /** Morton-ordered bounding volume tree: each rectangle is stored once, even for very long wires. */
    private static final class SpatialIndex {
        private static final int LEAF_SIZE = 12;
        private record Branch(Bounds bounds, int from, int to, Branch left, Branch right) {}

        private final Bounds[] entries;
        private final int[] order;
        private final Branch root;

        SpatialIndex(Bounds[] entries) {
            this.entries = entries;
            order = new int[entries.length];
            if (entries.length == 0) {
                root = null;
                return;
            }
            var extent = new Extent();
            for (var b : entries) extent.add(b);
            var all = extent.bounds();
            double xScale = 65535 / all.width(), yScale = 65535 / all.height();
            var keys = new long[entries.length];
            for (int i = 0; i < entries.length; i++) {
                var b = entries[i];
                int x = (int) ((b.x() - all.x() + b.width() / 2) * xScale);
                int y = (int) ((b.y() - all.y() + b.height() / 2) * yScale);
                int morton = spread(x) | (spread(y) << 1);
                keys[i] = ((long) morton << 32) | i;
            }
            Arrays.sort(keys);
            for (int i = 0; i < keys.length; i++) order[i] = (int) keys[i];
            root = build(0, order.length);
        }

        Bounds bounds() { return root == null ? null : root.bounds(); }

        private static int spread(int value) {
            value = (value | (value << 8)) & 0x00FF00FF;
            value = (value | (value << 4)) & 0x0F0F0F0F;
            value = (value | (value << 2)) & 0x33333333;
            return (value | (value << 1)) & 0x55555555;
        }

        private Branch build(int from, int to) {
            var extent = new Extent();
            if (to - from <= LEAF_SIZE) {
                for (int i = from; i < to; i++) extent.add(entries[order[i]]);
                return new Branch(extent.bounds(), from, to, null, null);
            }
            int mid = (from + to) >>> 1;
            var left = build(from, mid);
            var right = build(mid, to);
            extent.add(left.bounds());
            extent.add(right.bounds());
            return new Branch(extent.bounds(), from, to, left, right);
        }

        void query(Bounds viewport, IntArrayList out) {
            out.clear();
            query(root, viewport, out);
        }

        private void query(Branch branch, Bounds viewport, IntArrayList out) {
            if (branch == null || !intersects(branch.bounds(), viewport)) return;
            var b = branch.bounds();
            if (b.x() >= viewport.x() && b.y() >= viewport.y()
                    && b.x() + b.width() <= viewport.x() + viewport.width()
                    && b.y() + b.height() <= viewport.y() + viewport.height()) {
                out.addElements(out.size(), order, branch.from(), branch.to() - branch.from());
            } else if (branch.left() != null) {
                query(branch.left(), viewport, out);
                query(branch.right(), viewport, out);
            } else {
                for (int i = branch.from(); i < branch.to(); i++) {
                    int id = order[i];
                    if (intersects(entries[id], viewport)) out.add(id);
                }
            }
        }

        int lastAt(double x, double y, IntPredicate filter) { return lastAt(root, x, y, filter, -1); }

        private int lastAt(Branch branch, double x, double y, IntPredicate filter, int best) {
            if (branch == null || !branch.bounds().contains(x, y)) return best;
            if (branch.left() != null) {
                best = lastAt(branch.left(), x, y, filter, best);
                return lastAt(branch.right(), x, y, filter, best);
            }
            for (int i = branch.from(); i < branch.to(); i++) {
                int id = order[i];
                if (id > best && entries[id].contains(x, y) && filter.test(id)) best = id;
            }
            return best;
        }
    }
}
