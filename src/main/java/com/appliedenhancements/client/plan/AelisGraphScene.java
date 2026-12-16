package com.appliedenhancements.client.plan;

import com.appliedenhancements.client.plan.AelisGraphInteraction.Bounds;
import com.appliedenhancements.client.plan.AelisGraphLayout.Box;
import com.appliedenhancements.client.plan.AelisGraphLayout.Drawing;
import com.appliedenhancements.client.plan.AelisGraphLayout.Group;
import com.appliedenhancements.client.plan.AelisGraphLayout.Orientation;
import com.appliedenhancements.plan.AelisPlanGraph;
import com.appliedenhancements.plan.AelisPlanGraph.Edge;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;

/** Compiled snapshot of a layout and its client-local positions, owned by the client thread. */
final class AelisGraphScene {
    record Cycle(Group group, Bounds bounds) {
        boolean headerContains(double y) {
            return group.collapsed() || y < bounds.y() + 17;
        }
    }

    enum WireKind { NORMAL, CATALYST, CARRIER_DOWN, CARRIER_UP }

    record Wire(int from, int to, boolean internal, boolean alternative, boolean longSpan, WireKind kind) {
        Wire(int from, int to, boolean internal, boolean alternative, boolean longSpan) {
            this(from, to, internal, alternative, longSpan, WireKind.NORMAL);
        }
    }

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
        static final int DOTS = 9;
        private final Wire wire;
        private final long[] dots = new long[DOTS];
        private final Bounds bounds;

        Arrow(Wire wire, int x, int y, int dx, int dy) {
            this.wire = wire;
            int idx = 0;
            dots[idx++] = point(x, y);
            // Filled 3-row triangle: row 1 has 3 pixels, row 2 has 5 pixels.
            for (int r = 1; r <= 2; r++) {
                for (int s = -r; s <= r; s++) {
                    dots[idx++] = point(x - dx * r + dy * s, y - dy * r + dx * s);
                }
            }
            int minX = x, maxX = x, minY = y, maxY = y;
            for (int i = 1; i < DOTS; i++) {
                int px = x(i), py = y(i);
                minX = Math.min(minX, px);
                maxX = Math.max(maxX, px);
                minY = Math.min(minY, py);
                maxY = Math.max(maxY, py);
            }
            bounds = new Bounds(minX, minY, maxX - minX + 1, maxY - minY + 1);
        }

        @Override public Wire wire() { return wire; }
        @Override public Bounds bounds() { return bounds; }
        int x(int dot) { return (int) (dots[dot] >> 32); }
        int y(int dot) { return (int) dots[dot]; }
        private static long point(int x, int y) { return ((long) x << 32) | Integer.toUnsignedLong(y); }
    }

    /** Cached full upstream/downstream chain membership for a selected node. */
    static final class Chain {
        final int selected;
        final BitSet ancestors;
        final BitSet descendants;

        Chain(int selected, BitSet ancestors, BitSet descendants) {
            this.selected = selected;
            this.ancestors = ancestors;
            this.descendants = descendants;
        }

        boolean active() { return selected >= 0; }
        boolean isRelatedNode(int node) {
            return !active() || node == selected || ancestors.get(node) || descendants.get(node);
        }
        boolean isUpstreamNode(int node) { return active() && ancestors.get(node); }
        boolean isDownstreamNode(int node) { return active() && descendants.get(node); }
        boolean isUpstreamWire(Wire w) {
            return active() && ancestors.get(w.from()) && (w.to() == selected || ancestors.get(w.to()));
        }
        boolean isDownstreamWire(Wire w) {
            return active() && (w.from() == selected || descendants.get(w.from())) && descendants.get(w.to());
        }
    }

    private final Box[] boxes;
    private final Box[] nodesInPaintOrder;
    private final Cycle[] cycleByNode;
    private final Cycle[] cycles;
    private final Mark[] marks;
    private final Orientation orientation;
    private final double[] layers;
    private final int[] providerOffsets;
    private final List<Edge> providerEdges;
    private final int[] consumerOffsets;
    private final List<Edge> consumerEdges;
    private final Map<Integer, Integer> foldedCounts;
    private final AelisGraphCycleRoles cycleRoles;
    private final SpatialIndex nodeIndex, cycleIndex, markIndex;
    private final Bounds bounds;
    private final Visible visible = new Visible();
    private Chain cachedChain = new Chain(-1, new BitSet(), new BitSet());

    AelisGraphScene(AelisPlanGraph graph, Drawing drawing, AelisGraphInteraction interaction) {
        this(graph, drawing, interaction, null);
    }

    AelisGraphScene(AelisPlanGraph graph, Drawing drawing, AelisGraphInteraction interaction,
            AelisGraphCycleRoles cycleRoles) {
        int n = graph.keys().size();
        this.cycleRoles = cycleRoles == null ? AelisGraphCycleRoles.EMPTY : cycleRoles;
        orientation = drawing.orientation();
        foldedCounts = drawing.foldedCounts();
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
        var layerCoords = new double[drawing.groups().size()];
        int layerCount = 0;
        var representative = new int[n];
        Arrays.setAll(representative, i -> i);
        boolean horizontal = orientation == Orientation.HORIZONTAL;
        for (var group : drawing.groups()) {
            double primary = horizontal ? group.x() : group.y();
            if (layerCount == 0 || layerCoords[layerCount - 1] != primary) layerCoords[layerCount++] = primary;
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
        layers = Arrays.copyOf(layerCoords, layerCount);
        Arrays.sort(layers);

        var edges = graph.edges();
        providerOffsets = new int[n + 1];
        consumerOffsets = new int[n + 1];
        for (var edge : edges) {
            providerOffsets[edge.consumer() + 1]++;
            consumerOffsets[edge.input() + 1]++;
        }
        for (int i = 1; i <= n; i++) {
            providerOffsets[i] += providerOffsets[i - 1];
            consumerOffsets[i] += consumerOffsets[i - 1];
        }
        int[] nextProvider = providerOffsets.clone();
        int[] nextConsumer = consumerOffsets.clone();
        var providers = new Edge[edges.size()];
        var consumers = new Edge[edges.size()];
        int[] groupOf = drawing.groupOf();
        int[] layerOf = drawing.layerOf();

        var routed = new LongOpenHashSet();
        var pendingExternal = new ArrayList<PendingWire>(edges.size());
        var routes = new ArrayList<Mark>(edges.size() * 4);

        // Precompute any paired slim carrier bounds sitting directly below a main cyclic node.
        var carrierBelow = new Bounds[n];
        if (!this.cycleRoles.isEmpty()) {
            for (int node = 0; node < n; node++) {
                if (!this.cycleRoles.isIntermediate(node) || boxes[node] == null) continue;
                int parent = this.cycleRoles.carrierParent(node);
                if (parent >= 0 && parent < n && boxes[parent] != null) {
                    var pb = endpoints[parent];
                    var cb = endpoints[node];
                    if (cb.y() >= pb.y() + pb.height() - 1) {
                        var existing = carrierBelow[parent];
                        if (existing == null) {
                            carrierBelow[parent] = cb;
                        } else {
                            double minX = Math.min(existing.x(), cb.x());
                            double minY = Math.min(existing.y(), cb.y());
                            double maxX = Math.max(existing.x() + existing.width(), cb.x() + cb.width());
                            double maxY = Math.max(existing.y() + existing.height(), cb.y() + cb.height());
                            carrierBelow[parent] = new Bounds(minX, minY, maxX - minX, maxY - minY);
                        }
                    }
                }
            }
        }

        // Track bidirectional internal pairs so horizontal catalyst arrows can offset cleanly if two-way.
        var internalPairs = new LongOpenHashSet();
        for (var edge : edges) {
            if (!edge.alternative() && groupOf[edge.consumer()] == groupOf[edge.input()]) {
                internalPairs.add(((long) edge.consumer() << 32) | Integer.toUnsignedLong(edge.input()));
            }
        }

        for (var edge : edges) {
            int from = edge.consumer(), to = edge.input();
            providers[nextProvider[from]++] = edge;
            consumers[nextConsumer[to]++] = edge;
            var a = endpoints[from];
            var b = endpoints[to];
            if (a == null || b == null || a == b && boxes[from] == null) continue;
            boolean sameGroup = groupOf[from] == groupOf[to];
            // Suppress outgoing external wires from a user-folded non-cyclic branch.
            if (!sameGroup && foldedCounts.containsKey(from)) continue;
            long routeKey = ((long) representative[from] << 32) | ((long) representative[to] << 1)
                    | (edge.alternative() ? 1 : 0);
            if (!routed.add(routeKey)) continue;
            boolean internal = sameGroup && !edge.alternative();
            int span = layerOf.length == n && layerOf[from] >= 0 && layerOf[to] >= 0
                    ? Math.abs(layerOf[to] - layerOf[from]) : 1;
            if (internal || from == to) {
                var kind = classifyInternalWire(from, to, a, b, this.cycleRoles);
                var wire = new Wire(from, to, true, edge.alternative(), false, kind);
                if (kind == WireKind.CARRIER_DOWN) {
                    int x = carrierVerticalX(a, b, true);
                    int y1 = pixel(a.y() + a.height());
                    int y2 = pixel(b.y() - 2);
                    route(routes, wire, x, y1, x, (y1 + y2) / 2, x, (y1 + y2) / 2, x, y2, 0, 1);
                } else if (kind == WireKind.CARRIER_UP) {
                    int x = carrierVerticalX(b, a, false);
                    int y1 = pixel(a.y());
                    int y2 = pixel(b.y() + b.height() + 2);
                    route(routes, wire, x, y1, x, (y1 + y2) / 2, x, (y1 + y2) / 2, x, y2, 0, -1);
                } else if (kind == WireKind.CATALYST) {
                    boolean twoWay = internalPairs.contains(((long) to << 32) | Integer.toUnsignedLong(from));
                    routeCatalystHorizontal(routes, wire, a, b, twoWay);
                } else {
                    loop(routes, wire, a, b, cycleBounds(from));
                }
            } else {
                var wire = new Wire(from, to, false, edge.alternative(), span > 1, WireKind.NORMAL);
                pendingExternal.add(new PendingWire(wire, representative[from], representative[to],
                        a, b, sameGroup, cycleBounds(from), cycleBounds(to), carrierBelow[from]));
            }
        }

        routeExternalWires(routes, pendingExternal, horizontal);

        providerEdges = List.of(providers);
        consumerEdges = List.of(consumers);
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

    private static WireKind classifyInternalWire(int from, int to, Bounds a, Bounds b,
            AelisGraphCycleRoles roles) {
        if (roles == null || roles.isEmpty() || from == to) return WireKind.NORMAL;
        if (!roles.isIntermediate(from) && roles.isIntermediate(to)
                && roles.carrierParent(to) == from
                && b.y() >= a.y() + a.height() - 1
                && Math.min(a.x() + a.width(), b.x() + b.width()) - Math.max(a.x(), b.x()) >= 16) {
            return WireKind.CARRIER_DOWN;
        }
        if (roles.isIntermediate(from) && !roles.isIntermediate(to)
                && roles.carrierParent(from) == to
                && a.y() >= b.y() + b.height() - 1
                && Math.min(a.x() + a.width(), b.x() + b.width()) - Math.max(a.x(), b.x()) >= 16) {
            return WireKind.CARRIER_UP;
        }
        if (!roles.isIntermediate(from) && !roles.isIntermediate(to)) {
            int dir = a.x() < b.x() ? 1 : -1;
            double gap = dir > 0 ? b.x() - (a.x() + a.width()) : a.x() - (b.x() + b.width());
            if (gap >= 12 && Math.abs((a.y() + a.height() / 2.0) - (b.y() + b.height() / 2.0)) < 28) {
                return WireKind.CATALYST;
            }
        }
        return WireKind.NORMAL;
    }

    private static int carrierVerticalX(Bounds main, Bounds carrier, boolean down) {
        double overlapLeft = Math.max(main.x() + 10, carrier.x() + 10);
        double overlapRight = Math.min(main.x() + main.width() - 10, carrier.x() + carrier.width() - 10);
        double center = (overlapLeft + overlapRight) / 2.0;
        double offset = Math.min(20.0, Math.max(8.0, (overlapRight - overlapLeft) * 0.24));
        double x = down ? center - offset : center + offset;
        return pixel(net.minecraft.util.Mth.clamp(x, overlapLeft, Math.max(overlapLeft, overlapRight)));
    }

    private static void routeCatalystHorizontal(List<Mark> out, Wire wire, Bounds a, Bounds b, boolean twoWay) {
        int dir = a.x() < b.x() ? 1 : -1;
        int from = pixel(a.x() + (dir > 0 ? a.width() : 0));
        int to = pixel(b.x() + (dir > 0 ? -3 : b.width() + 3));
        double port = !twoWay ? 0.5 : (dir > 0 ? 0.36 : 0.64);
        int y1 = pixel(a.y() + a.height() * port);
        int y2 = pixel(b.y() + b.height() * port);
        int mid = (from + to) / 2;
        route(out, wire, from, y1, mid, y1, mid, y2, to, y2, dir, 0);
    }

    private record PendingWire(Wire wire, int repFrom, int repTo, Bounds a, Bounds b,
            boolean sameGroup, Bounds sourceCycle, Bounds targetCycle, Bounds carrierBelow) {}

    private static void routeExternalWires(List<Mark> out, List<PendingWire> pending, boolean horizontal) {
        if (pending.isEmpty()) return;
        int m = pending.size();
        // 1. Distribute ports along source and target edges sorted by counterpart center.
        var outBuckets = new HashMap<Integer, List<Integer>>();
        var inBuckets = new HashMap<Integer, List<Integer>>();
        for (int i = 0; i < m; i++) {
            var pw = pending.get(i);
            outBuckets.computeIfAbsent(pw.repFrom(), k -> new ArrayList<>()).add(i);
            inBuckets.computeIfAbsent(pw.repTo(), k -> new ArrayList<>()).add(i);
        }
        int[] srcPort = new int[m];
        int[] dstPort = new int[m];
        for (var list : outBuckets.values()) {
            list.sort(Comparator.comparingDouble(i -> {
                var b = pending.get(i).b();
                return horizontal ? b.y() + b.height() / 2.0 : b.x() + b.width() / 2.0;
            }));
            var firstPw = pending.get(list.get(0));
            if (!horizontal && firstPw.carrierBelow() != null) {
                assignShoulderPorts(list, pending, srcPort);
            } else {
                int count = list.size();
                for (int k = 0; k < count; k++) {
                    var a = pending.get(list.get(k)).a();
                    srcPort[list.get(k)] = distributedPort(a, horizontal, k, count);
                }
            }
        }
        for (var list : inBuckets.values()) {
            list.sort(Comparator.comparingDouble(i -> {
                var a = pending.get(i).a();
                return horizontal ? a.y() + a.height() / 2.0 : a.x() + a.width() / 2.0;
            }));
            int count = list.size();
            for (int k = 0; k < count; k++) {
                var b = pending.get(list.get(k)).b();
                dstPort[list.get(k)] = distributedPort(b, horizontal, k, count);
            }
        }

        // 2. Compute primary endpoints and group by corridor to assign non-overlapping tracks.
        int[] p1 = new int[m];
        int[] p2 = new int[m];
        int[] minMid = new int[m];
        int[] dirArr = new int[m];
        var corridors = new HashMap<Long, List<Integer>>();

        for (int i = 0; i < m; i++) {
            var pw = pending.get(i);
            var a = pw.a();
            var b = pw.b();
            var cycle = pw.targetCycle();
            minMid[i] = Integer.MIN_VALUE;
            if (horizontal) {
                double targetX = cycle != null && !pw.sameGroup() && a.x() + a.width() <= cycle.x() ? cycle.x() : b.x();
                int dir = targetX >= a.x() ? 1 : -1;
                p1[i] = pixel(a.x() + (dir > 0 ? a.width() : 0));
                p2[i] = pixel(targetX + (dir > 0 ? -2 : b.width() + 2));
                dirArr[i] = dir;
            } else {
                double targetY = cycle != null && !pw.sameGroup() && a.y() + a.height() <= cycle.y() ? cycle.y() : b.y();
                int dir = targetY >= a.y() ? 1 : -1;
                p1[i] = pixel(a.y() + (dir > 0 ? a.height() : 0));
                p2[i] = pixel(targetY + (dir > 0 ? -2 : b.height() + 2));
                dirArr[i] = dir;
                if (dir > 0 && !pw.sameGroup() && pw.sourceCycle() != null) {
                    int cycleBottom = pixel(pw.sourceCycle().y() + pw.sourceCycle().height());
                    if (p2[i] > cycleBottom + 8) {
                        minMid[i] = cycleBottom + 6;
                    }
                }
            }
            int bucket1 = p1[i] / 8;
            int bucket2 = p2[i] / 8;
            long corridorKey = ((long) bucket1 << 32) | Integer.toUnsignedLong(bucket2);
            corridors.computeIfAbsent(corridorKey, k -> new ArrayList<>()).add(i);
        }

        // 3. Assign tracks via greedy interval packing within each corridor.
        int[] midCoord = new int[m];
        for (var list : corridors.values()) {
            if (list.size() == 1) {
                int i = list.get(0);
                int effP1 = Math.max(p1[i], minMid[i]);
                midCoord[i] = (effP1 + p2[i]) / 2;
                continue;
            }
            list.sort(Comparator.comparingInt((Integer i) -> Math.min(srcPort[i], dstPort[i]))
                    .thenComparingInt(i -> Math.max(srcPort[i], dstPort[i])));
            var trackEnd = new ArrayList<Integer>();
            int[] trackOf = new int[list.size()];
            for (int idx = 0; idx < list.size(); idx++) {
                int i = list.get(idx);
                int lo = Math.min(srcPort[i], dstPort[i]);
                int hi = Math.max(srcPort[i], dstPort[i]);
                int chosen = -1;
                for (int t = 0; t < trackEnd.size(); t++) {
                    if (trackEnd.get(t) + 6 < lo) {
                        chosen = t;
                        trackEnd.set(t, hi);
                        break;
                    }
                }
                if (chosen < 0) {
                    chosen = trackEnd.size();
                    trackEnd.add(hi);
                }
                trackOf[idx] = chosen;
            }
            int tracks = trackEnd.size();
            for (int idx = 0; idx < list.size(); idx++) {
                int i = list.get(idx);
                int effP1 = Math.max(p1[i], minMid[i]);
                int baseMid = (effP1 + p2[i]) / 2;
                int avail = Math.max(0, Math.abs(p2[i] - effP1) - 10);
                if (tracks <= 1 || avail < 4) {
                    midCoord[i] = baseMid;
                } else {
                    double step = Math.min(4.0, (double) avail / tracks);
                    double offset = (trackOf[idx] - (tracks - 1) / 2.0) * step;
                    int loBound = Math.min(effP1, p2[i]) + 4;
                    int hiBound = Math.max(effP1, p2[i]) - 4;
                    midCoord[i] = net.minecraft.util.Mth.clamp((int) Math.round(baseMid + offset), loBound, hiBound);
                }
            }
        }

        // 4. Emit orthogonal routes.
        for (int i = 0; i < m; i++) {
            var wire = pending.get(i).wire();
            int dir = dirArr[i];
            if (horizontal) {
                route(out, wire, p1[i], srcPort[i], midCoord[i], srcPort[i],
                        midCoord[i], dstPort[i], p2[i], dstPort[i], dir, 0);
            } else {
                route(out, wire, srcPort[i], p1[i], srcPort[i], midCoord[i],
                        dstPort[i], midCoord[i], dstPort[i], p2[i], 0, dir);
            }
        }
    }

    /** Routes external wires from a main cyclic node through its left/right shoulders outside its slim carrier. */
    private static void assignShoulderPorts(List<Integer> list, List<PendingWire> pending, int[] srcPort) {
        var first = pending.get(list.get(0));
        var a = first.a();
        var carrier = first.carrierBelow();
        double center = a.x() + a.width() / 2.0;
        var leftSide = new ArrayList<Integer>();
        var rightSide = new ArrayList<Integer>();
        for (int i : list) {
            var b = pending.get(i).b();
            double bx = b.x() + b.width() / 2.0;
            if (bx <= center) leftSide.add(i);
            else rightSide.add(i);
        }
        double leftLo = a.x() + 7;
        double leftHi = Math.max(leftLo, Math.min(a.x() + a.width() * 0.25, carrier.x() - 6));
        double rightHi = a.x() + a.width() - 7;
        double rightLo = Math.min(rightHi, Math.max(a.x() + a.width() * 0.75, carrier.x() + carrier.width() + 6));
        for (int k = 0; k < leftSide.size(); k++) {
            double frac = leftSide.size() == 1 ? 0.5 : (double) k / (leftSide.size() - 1);
            srcPort[leftSide.get(k)] = pixel(leftLo + (leftHi - leftLo) * frac);
        }
        for (int k = 0; k < rightSide.size(); k++) {
            double frac = rightSide.size() == 1 ? 0.5 : (double) k / (rightSide.size() - 1);
            srcPort[rightSide.get(k)] = pixel(rightLo + (rightHi - rightLo) * frac);
        }
    }

    private static int distributedPort(Bounds b, boolean horizontal, int index, int count) {
        double start = horizontal ? b.y() : b.x();
        double span = horizontal ? b.height() : b.width();
        if (count <= 1) return pixel(start + span / 2.0);
        double frac = 0.22 + 0.56 * index / (count - 1);
        return pixel(start + span * frac);
    }

    Orientation orientation() { return orientation; }
    AelisGraphCycleRoles cycleRoles() { return cycleRoles; }
    Box box(int node) { return node >= 0 && node < boxes.length ? boxes[node] : null; }
    Cycle cycle(int node) { return node >= 0 && node < boxes.length ? cycleByNode[node] : null; }
    Bounds cycleBounds(int node) { var cycle = cycle(node); return cycle == null ? null : cycle.bounds(); }
    Bounds bounds() { return bounds; }
    int nodeCount() { return boxes.length; }
    int visibleNodeCount() { return nodesInPaintOrder.length; }

    int foldedCount(int node) { return foldedCounts.getOrDefault(node, 0); }

    boolean canFoldNode(int node) {
        if (node < 0 || node >= boxes.length || cycleByNode[node] != null) return false;
        for (var edge : providerEdges(node)) {
            if (edge.input() != node) return true;
        }
        return false;
    }

    /** Bottom-right fold toggle hitbox on a non-cyclic node card. */
    boolean foldBadgeAt(Box box, double wx, double wy) {
        if (box == null || !canFoldNode(box.node())) return false;
        double left = box.x() + box.width() - 22;
        double top = box.y() + 2;
        return wx >= left && wx < box.x() + box.width() && wy >= top && wy < top + 14;
    }

    /** Direct dependencies (inputs), including alternate providers, even when filtered or folded out. */
    List<Edge> providerEdges(int consumer) {
        return consumer >= 0 && consumer < boxes.length
                ? providerEdges.subList(providerOffsets[consumer], providerOffsets[consumer + 1]) : List.of();
    }

    /** Direct upstream consumers (used by), even when filtered or folded out. */
    List<Edge> consumerEdges(int input) {
        return input >= 0 && input < boxes.length
                ? consumerEdges.subList(consumerOffsets[input], consumerOffsets[input + 1]) : List.of();
    }

    /** Full upstream (ancestors) and downstream (descendants) chain for a selected node, cached. */
    Chain chainFor(int selected) {
        if (cachedChain.selected == selected) return cachedChain;
        int n = boxes.length;
        if (selected < 0 || selected >= n) {
            cachedChain = new Chain(-1, new BitSet(), new BitSet());
            return cachedChain;
        }
        var ancestors = new BitSet(n);
        var queue = new ArrayDeque<Integer>();
        queue.add(selected);
        while (!queue.isEmpty()) {
            int cur = queue.remove();
            for (var edge : consumerEdges(cur)) {
                int parent = edge.consumer();
                if (parent != selected && !ancestors.get(parent)) {
                    ancestors.set(parent);
                    queue.add(parent);
                }
            }
        }
        var descendants = new BitSet(n);
        queue.add(selected);
        while (!queue.isEmpty()) {
            int cur = queue.remove();
            for (var edge : providerEdges(cur)) {
                int child = edge.input();
                if (child != selected && !descendants.get(child)) {
                    descendants.set(child);
                    queue.add(child);
                }
            }
        }
        cachedChain = new Chain(selected, ancestors, descendants);
        return cachedChain;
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
    double layerCoord(int index) { return layers[index]; }
    int firstLayerAtOrAfter(double coord) {
        int index = Arrays.binarySearch(layers, coord);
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
            double xScale = all.width() > 0 ? 65535 / all.width() : 0;
            double yScale = all.height() > 0 ? 65535 / all.height() : 0;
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
