package com.appliedenhancements.client.plan;

import static org.junit.jupiter.api.Assertions.*;

import appeng.api.stacks.AEKey;
import com.appliedenhancements.client.plan.AelisGraphLayout.Orientation;
import com.appliedenhancements.plan.AelisPlanGraph;
import com.appliedenhancements.plan.AelisPlanGraph.Edge;
import com.appliedenhancements.test.TestAEKey;
import java.math.BigInteger;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class AelisGraphEnhancementsTest {
    private static List<AEKey> keys(String... names) {
        return java.util.Arrays.stream(names).<AEKey>map(TestAEKey::new).toList();
    }

    @Test
    void longestPathLayeringPushesSharedDependencyBelowIntermediateConsumer() {
        // 0 -> 1, 0 -> 2, 1 -> 2 (diamond: 2 should sit on layer 2, not layer 1).
        var graph = new AelisPlanGraph(keys("root", "mid", "shared"), List.of(
                new Edge(0, 1, false),
                new Edge(0, 2, false),
                new Edge(1, 2, false)), 0, true);
        var drawing = AelisGraphLayout.buildTree(graph, null, Set.of(), Set.of(), Set.of(),
                Map.of(), Orientation.VERTICAL);
        assertEquals(0, drawing.layerOf()[0]);
        assertEquals(1, drawing.layerOf()[1]);
        assertEquals(2, drawing.layerOf()[2]);
        var byNode = boxesByNode(drawing);
        assertTrue(byNode.get(0).y() < byNode.get(1).y());
        assertTrue(byNode.get(1).y() < byNode.get(2).y());
    }

    @Test
    void horizontalOrientationProgressesLeftToRightWithoutOverlap() {
        var graph = new AelisPlanGraph(keys("root", "a", "b", "leaf"), List.of(
                new Edge(0, 1, false),
                new Edge(0, 2, false),
                new Edge(1, 3, false),
                new Edge(2, 3, false)), 0, true);
        var drawing = AelisGraphLayout.buildTree(graph, null, Set.of(), Set.of(), Set.of(),
                Map.of(), Orientation.HORIZONTAL);
        assertEquals(Orientation.HORIZONTAL, drawing.orientation());
        var byNode = boxesByNode(drawing);
        assertTrue(byNode.get(0).x() + byNode.get(0).width() < byNode.get(1).x());
        assertTrue(byNode.get(0).x() + byNode.get(0).width() < byNode.get(2).x());
        assertTrue(byNode.get(1).x() + byNode.get(1).width() < byNode.get(3).x());
        assertNoOverlap(drawing.boxes());
    }

    @Test
    void barycenterReducesCrossingsBetweenParentsAndReversedIdChildren() {
        // root -> pLeft (1), root -> pRight (2)
        // pLeft (1) -> cLeft (4), pRight (2) -> cRight (3)
        // Even though cRight has smaller ID (3 < 4), barycenter should place cLeft under pLeft and cRight under pRight.
        var graph = new AelisPlanGraph(keys("root", "p_left", "p_right", "c_right", "c_left"), List.of(
                new Edge(0, 1, false),
                new Edge(0, 2, false),
                new Edge(1, 4, false),
                new Edge(2, 3, false)), 0, true);
        var drawing = AelisGraphLayout.buildTree(graph, null, Set.of(), Set.of(), Set.of(),
                Map.of(), Orientation.VERTICAL);
        var byNode = boxesByNode(drawing);
        boolean pLeftBeforeRight = byNode.get(1).x() < byNode.get(2).x();
        boolean cLeftBeforeRight = byNode.get(4).x() < byNode.get(3).x();
        assertEquals(pLeftBeforeRight, cLeftBeforeRight, "Children should align under their respective parents");
        assertNoOverlap(drawing.boxes());
    }

    @Test
    void crossingWiresReceiveSeparateTracksInCorridor() {
        // Two nodes on L1 cross to two nodes on L2 (forced via opposite connections).
        var graph = new AelisPlanGraph(keys("root", "p1", "p2", "c1", "c2"), List.of(
                new Edge(0, 1, false),
                new Edge(0, 2, false),
                new Edge(1, 3, false),
                new Edge(1, 4, false),
                new Edge(2, 3, false),
                new Edge(2, 4, false)), 0, true);
        var drawing = AelisGraphLayout.buildTree(graph, null, Set.of(), Set.of(), Set.of(),
                Map.of(), Orientation.VERTICAL);
        var scene = new AelisGraphScene(graph, drawing, new AelisGraphInteraction(AelisGraphLayout.CYCLE_SIDE_INSET));
        var crossingYs = new HashSet<Integer>();
        var all = scene.visible(scene.bounds());
        for (int i = 0; i < all.marks.size(); i++) {
            var mark = scene.markInPaintOrder(all.marks.getInt(i));
            if (mark instanceof AelisGraphScene.Segment seg && seg.horizontal()) {
                if ((seg.wire().from() == 1 || seg.wire().from() == 2)
                        && (seg.wire().to() == 3 || seg.wire().to() == 4)) {
                    crossingYs.add(seg.fixed());
                }
            }
        }
        assertTrue(crossingYs.size() >= 2, "Overlapping wires in a corridor should be separated into distinct tracks");
    }

    @Test
    void ordinarySubtreeFoldingHidesExclusiveDescendantsAndCountsThem() {
        // 0 -> 1 -> 2 -> 3, and 0 -> 4 -> 3 (so 2 is exclusive to 1, while 3 is shared with 4).
        var graph = new AelisPlanGraph(keys("root", "branch_a", "only_a", "shared", "branch_b"), List.of(
                new Edge(0, 1, false),
                new Edge(1, 2, false),
                new Edge(2, 3, false),
                new Edge(0, 4, false),
                new Edge(4, 3, false)), 0, true);
        var drawing = AelisGraphLayout.buildTree(graph, null, Set.of(), Set.of(1), Set.of(),
                Map.of(), Orientation.VERTICAL);
        var visibleNodes = drawing.boxes().stream().map(AelisGraphLayout.Box::node).collect(java.util.stream.Collectors.toSet());
        assertTrue(visibleNodes.containsAll(Set.of(0, 1, 4, 3)));
        assertFalse(visibleNodes.contains(2), "Exclusive descendant of folded branch should be hidden");
        assertEquals(1, drawing.foldedCounts().get(1));
    }

    @Test
    void satisfiedLeafPruningRemovesPureStockBranchesOnly() {
        // 0 -> 1 (craft) -> 2 (stock), 0 -> 3 (stock) -> 4 (stock)
        var graph = new AelisPlanGraph(keys("root", "craft", "stock_leaf", "stock_branch", "stock_sub"), List.of(
                new Edge(0, 1, false),
                new Edge(1, 2, false),
                new Edge(0, 3, false),
                new Edge(3, 4, false)), 0, true);
        var drawing = AelisGraphLayout.buildTree(graph, null, Set.of(), Set.of(), Set.of(2, 3, 4),
                Map.of(), Orientation.VERTICAL);
        var visibleNodes = drawing.boxes().stream().map(AelisGraphLayout.Box::node).collect(java.util.stream.Collectors.toSet());
        assertEquals(Set.of(0, 1), visibleNodes);
    }

    @Test
    void sceneComputesFullUpstreamAndDownstreamChainsAndConsumerEdges() {
        // 0 -> 1 -> 2 -> 3, and 0 -> 4 (unrelated branch)
        var graph = new AelisPlanGraph(keys("root", "a", "b", "c", "other"), List.of(
                new Edge(0, 1, false),
                new Edge(1, 2, false),
                new Edge(2, 3, false),
                new Edge(0, 4, false)), 0, true);
        var drawing = AelisGraphLayout.buildTree(graph, null, Set.of(), Set.of(), Set.of(),
                Map.of(), Orientation.VERTICAL);
        var scene = new AelisGraphScene(graph, drawing, new AelisGraphInteraction(AelisGraphLayout.CYCLE_SIDE_INSET));
        assertEquals(1, scene.consumerEdges(2).size());
        assertEquals(1, scene.consumerEdges(2).getFirst().consumer());

        var chain = scene.chainFor(2);
        assertTrue(chain.isUpstreamNode(0));
        assertTrue(chain.isUpstreamNode(1));
        assertTrue(chain.isDownstreamNode(3));
        assertFalse(chain.isRelatedNode(4));
    }

    @Test
    void outlineHandlesSharedNodesCyclesAndExpandPathTo() {
        // 0 -> 1 -> 2 -> 1 (cycle), 0 -> 3 -> 2 (shared ref to 2)
        var graph = new AelisPlanGraph(keys("root", "a", "b", "c"), List.of(
                new Edge(0, 1, false),
                new Edge(1, 2, false),
                new Edge(2, 1, false),
                new Edge(0, 3, false),
                new Edge(3, 2, false)), 0, true);
        var expanded = new HashSet<>(Set.of(0, 1, 2, 3));
        var entries = AelisGraphOutline.buildEntries(graph, expanded, null, Set.of(), Map.of());
        assertFalse(entries.isEmpty());
        // Node 1 appears once as primary and once as cyclic back-reference under 2.
        assertTrue(entries.stream().anyMatch(e -> e.node() == 1 && !e.sharedRef()));
        assertTrue(entries.stream().anyMatch(e -> e.node() == 1 && e.sharedRef() && e.cyclicRef()));
        // Node 2 appears once as primary and once as non-cyclic shared reference under 3.
        assertTrue(entries.stream().anyMatch(e -> e.node() == 2 && e.sharedRef() && !e.cyclicRef()));

        var minimalExpanded = new HashSet<Integer>();
        AelisGraphOutline.expandPathTo(graph, 2, minimalExpanded);
        assertTrue(minimalExpanded.contains(0));
        var expandedEntries = AelisGraphOutline.buildEntries(graph, minimalExpanded, null, Set.of(), Map.of());
        assertTrue(expandedEntries.stream().anyMatch(e -> e.node() == 2));
    }

    @Test
    void focusStateTracksAndTruncatesBreadcrumbs() {
        var state = new AelisGraphFocus.State();
        state.reset(0);
        state.visit(1);
        state.visit(2);
        state.visit(3);
        assertEquals(List.of(0, 1, 2, 3), state.trail);
        // Visiting an already-present node truncates forward history back to it.
        state.visit(1);
        assertEquals(List.of(0, 1), state.trail);
        state.visit(4);
        assertEquals(0, state.jumpCrumb(0));
        assertEquals(List.of(0), state.trail);
    }

    @Test
    void supplyRatioHandlesHugeBigIntegersWithoutOverflow() {
        BigInteger huge = BigInteger.ONE.shiftLeft(1200);
        BigInteger half = huge.shiftRight(1);
        assertEquals(0.5F, AelisGraphStyle.ratio(half, huge), 0.001F);
        assertEquals(1.0F, AelisGraphStyle.ratio(huge, huge), 0.0001F);
        assertEquals(0.0F, AelisGraphStyle.ratio(BigInteger.ZERO, huge), 0.0001F);
    }

    private static Map<Integer, AelisGraphLayout.Box> boxesByNode(AelisGraphLayout.Drawing drawing) {
        var map = new java.util.HashMap<Integer, AelisGraphLayout.Box>();
        for (var box : drawing.boxes()) map.put(box.node(), box);
        return map;
    }

    private static void assertNoOverlap(List<AelisGraphLayout.Box> boxes) {
        for (int i = 0; i < boxes.size(); i++) {
            for (int j = i + 1; j < boxes.size(); j++) {
                var a = boxes.get(i);
                var b = boxes.get(j);
                assertTrue(a.x() + a.width() <= b.x()
                        || b.x() + b.width() <= a.x()
                        || a.y() + a.height() <= b.y()
                        || b.y() + b.height() <= a.y(),
                        "Nodes " + a.node() + " and " + b.node() + " overlap");
            }
        }
    }
}
