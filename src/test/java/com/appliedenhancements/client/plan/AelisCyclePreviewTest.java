package com.appliedenhancements.client.plan;

import static org.junit.jupiter.api.Assertions.*;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import com.appliedenhancements.api.AelisCycleExecutionPlan;
import com.appliedenhancements.api.AelisCycleSeedPolicy;
import com.appliedenhancements.plan.AelisCyclePreview;
import com.appliedenhancements.plan.AelisPlanGraph;
import com.appliedenhancements.runtime.AelisCyclePreviewBuilder;
import com.appliedenhancements.test.TestAEKey;
import com.github.appliedenhancements.integration.ae2.AelisCycleExecutionPlanCarrier;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class AelisCyclePreviewTest {

    @Test
    void buildsExactThreeStepReactionRingWithConservationAndLiveDeltas() {
        var core = new TestAEKey("fusion_core");
        var embryo = new TestAEKey("active_embryo");
        var cluster = new TestAEKey("enriched_cluster");
        var dust = new TestAEKey("crystal_dust");
        var redstone = new TestAEKey("redstone");
        var glowstone = new TestAEKey("glowstone");
        var xp = new TestAEKey("liquid_xp");

        var p1Def = new TestAEKey("pat_activate");
        var p2Def = new TestAEKey("pat_enrich");
        var p3Def = new TestAEKey("pat_separate");

        var p1 = stubPattern(p1Def, Map.of(core, 1L, redstone, 32L), Map.of(embryo, 4L));
        var p2 = stubPattern(p2Def, Map.of(embryo, 1L, glowstone, 4L), Map.of(cluster, 2L));
        var p3 = stubPattern(p3Def, Map.of(cluster, 2L, xp, 2L), Map.of(core, 17L, dust, 4L));

        // 4 core + 128 redstone -> 16 embryo (4 crafts of p1)
        // 16 embryo + 64 glowstone -> 32 cluster (16 crafts of p2)
        // 32 cluster + 32 xp -> 68 core + 16 dust (4 crafts of p3: 4*2=8? Let's make 16 crafts of p3: 2 cluster -> 4.25? No, make exact!)
        p3 = stubPattern(p3Def, Map.of(cluster, 8L, xp, 8L), Map.of(core, 17L, dust, 4L));

        var steps = List.of(
                new AelisCycleExecutionPlan.Step(p1Def, 4, Map.of(core, 1L), Set.of()),
                new AelisCycleExecutionPlan.Step(p2Def, 16, Map.of(embryo, 1L), Set.of()),
                new AelisCycleExecutionPlan.Step(p3Def, 4, Map.of(cluster, 8L), Set.of()));
        var phase = new AelisCycleExecutionPlan.Phase(Set.of(), Map.of(
                p1Def, Map.of(embryo, 4L),
                p2Def, Map.of(cluster, 2L),
                p3Def, Map.of(core, 17L, dust, 4L)));
        var cycle = new AelisCycleExecutionPlan(steps, Map.of(core, 4L), Set.of(core, embryo, cluster),
                AelisCycleSeedPolicy.PRESERVE_MINIMUM, phase);

        var plan = new StubCyclicPlan(new GenericStack(core, 64), false,
                Map.of(p1, 4L, p2, 16L, p3, 4L), cycle);

        var preview = AelisCyclePreviewBuilder.build(plan);
        assertFalse(preview.isEmpty());
        assertTrue(preview.complete());
        assertFalse(preview.folded());
        assertEquals(3, preview.steps().size());
        assertEquals(BigInteger.valueOf(24), preview.totalFirings());

        // Check startup seed.
        assertEquals(1, preview.seeds().size());
        var seedEntry = preview.seeds().getFirst();
        assertEquals(core, preview.keys().get(seedEntry.keyIndex()));
        assertEquals(BigInteger.valueOf(4), seedEntry.required());
        assertEquals(BigInteger.ZERO, seedEntry.shortfall());

        // Check external inputs separated from cycle inputs.
        assertEquals(3, preview.externals().size());

        // Verify conservation identity on every cycle ledger row: seed + produced - consumed == delivered + retained.
        int coreIdx = preview.keys().indexOf(core);
        int dustIdx = preview.keys().indexOf(dust);
        for (var row : preview.ledger()) {
            if (row.isExternal()) continue;
            BigInteger lhs = row.seed().add(row.produced()).subtract(row.consumed());
            BigInteger rhs = row.delivered().add(row.retained());
            assertEquals(lhs, rhs, "Conservation failed for " + preview.keys().get(row.keyIndex()));
            if (row.keyIndex() == coreIdx) {
                assertEquals(BigInteger.valueOf(64), row.delivered());
                assertEquals(BigInteger.valueOf(4), row.retained());
            } else if (row.keyIndex() == dustIdx) {
                assertEquals(BigInteger.ZERO, row.delivered());
                assertEquals(BigInteger.valueOf(16), row.retained());
            }
        }
    }

    @Test
    void foldsLongStepChainsIntoBoundedPreview() {
        var a = new TestAEKey("mat_a");
        var b = new TestAEKey("mat_b");
        var steps = new ArrayList<AelisCycleExecutionPlan.Step>();
        var outputs = new LinkedHashMap<AEKey, Map<AEKey, Long>>();
        var patterns = new LinkedHashMap<IPatternDetails, Long>();
        for (int i = 0; i < 14; i++) {
            var def = new TestAEKey("step_" + i);
            AEKey in = i % 2 == 0 ? a : b;
            AEKey out = i % 2 == 0 ? b : a;
            steps.add(new AelisCycleExecutionPlan.Step(def, 1, Map.of(in, 1L), Set.of()));
            outputs.put(def, Map.of(out, 2L));
            patterns.put(stubPattern(def, Map.of(in, 1L), Map.of(out, 2L)), 1L);
        }
        var cycle = new AelisCycleExecutionPlan(steps, Map.of(a, 1L), Set.of(a, b),
                AelisCycleSeedPolicy.PRESERVE_MINIMUM, new AelisCycleExecutionPlan.Phase(Set.of(), outputs));
        var plan = new StubCyclicPlan(new GenericStack(a, 10), false, patterns, cycle);

        var preview = AelisCyclePreviewBuilder.build(plan);
        assertTrue(preview.folded());
        assertTrue(preview.steps().size() <= AelisCyclePreview.MAX_STEPS);
        assertTrue(preview.steps().stream().anyMatch(AelisCyclePreview.StepEntry::merged));
    }

    @Test
    void classifiesDualCycleRolesWithRetainedSeedsAndCompactTwoTierLayout() {
        var ember = new TestAEKey("ember_quartz");
        var emberDust = new TestAEKey("ember_dust");
        var fluix = new TestAEKey("fluix_crystal");
        var fluixDust = new TestAEKey("fluix_dust");
        var charged = new TestAEKey("charged_certus");
        var water = new TestAEKey("water");
        var lava = new TestAEKey("lava");

        // 0: ember, 1: emberDust, 2: fluix, 3: fluixDust, 4: charged, 5: water, 6: lava
        var graph = new AelisPlanGraph(
                List.of(ember, emberDust, fluix, fluixDust, charged, water, lava),
                List.of(
                        new AelisPlanGraph.Edge(0, 1, false),
                        new AelisPlanGraph.Edge(1, 0, false),
                        new AelisPlanGraph.Edge(0, 2, false),
                        new AelisPlanGraph.Edge(0, 6, false),
                        new AelisPlanGraph.Edge(2, 3, false),
                        new AelisPlanGraph.Edge(3, 2, false),
                        new AelisPlanGraph.Edge(2, 4, false),
                        new AelisPlanGraph.Edge(2, 5, false)),
                0, true);

        var preview = new AelisCyclePreview(
                List.of(ember, emberDust, fluix, fluixDust, charged, water, lava),
                List.of(
                        new AelisCyclePreview.SeedEntry(0, BigInteger.valueOf(1300), BigInteger.valueOf(1300), BigInteger.ZERO),
                        new AelisCyclePreview.SeedEntry(2, BigInteger.valueOf(56), BigInteger.valueOf(56), BigInteger.ZERO)),
                List.of(
                        new AelisCyclePreview.ExternalEntry(4, BigInteger.valueOf(4000), 0),
                        new AelisCyclePreview.ExternalEntry(5, BigInteger.valueOf(62500), 0),
                        new AelisCyclePreview.ExternalEntry(6, BigInteger.valueOf(62500), 1)),
                List.of(),
                List.of(
                        new AelisCyclePreview.RingNode(0, true, true, true),
                        new AelisCyclePreview.RingNode(2, true, false, true)),
                List.of(
                        new AelisCyclePreview.LedgerRow(0, BigInteger.valueOf(1300), BigInteger.valueOf(8000),
                                BigInteger.valueOf(4000), BigInteger.valueOf(4000), BigInteger.valueOf(1300),
                                true, false, true),
                        new AelisCyclePreview.LedgerRow(2, BigInteger.valueOf(56), BigInteger.valueOf(8044),
                                BigInteger.valueOf(4000), BigInteger.ZERO, BigInteger.valueOf(4100),
                                true, false, false)),
                AelisCycleSeedPolicy.PRESERVE_MINIMUM, BigInteger.valueOf(8250), true, false);

        var roles = AelisGraphCycleRoles.analyze(graph, preview);
        assertFalse(roles.isEmpty());

        var emberRole = roles.role(0);
        assertNotNull(emberRole);
        assertTrue(emberRole.mainRecipe());
        assertTrue(emberRole.catalyst());
        assertFalse(emberRole.intermediate());
        assertEquals(BigInteger.valueOf(1300), emberRole.seedRequired());
        assertEquals(BigInteger.valueOf(1300), emberRole.retained());

        var fluixRole = roles.role(2);
        assertNotNull(fluixRole);
        assertTrue(fluixRole.mainRecipe());
        assertTrue(fluixRole.catalyst());
        assertFalse(fluixRole.intermediate());
        assertEquals(BigInteger.valueOf(56), fluixRole.seedRequired());
        assertEquals(BigInteger.valueOf(4100), fluixRole.retained());

        var emberDustRole = roles.role(1);
        assertNotNull(emberDustRole);
        assertTrue(emberDustRole.intermediate());
        assertEquals(0, emberDustRole.carrierParent());

        var fluixDustRole = roles.role(3);
        assertNotNull(fluixDustRole);
        assertTrue(fluixDustRole.intermediate());
        assertEquals(2, fluixDustRole.carrierParent());

        // Verify both chained 2-node cycles (Ember -> Fluix) and merged 4-node SCC layout cleanly.
        var sizes = Map.of(
                0, new AelisGraphLayout.NodeSize(176, 48),
                1, new AelisGraphLayout.NodeSize(124, 24),
                2, new AelisGraphLayout.NodeSize(176, 48),
                3, new AelisGraphLayout.NodeSize(124, 24),
                4, new AelisGraphLayout.NodeSize(150, 44),
                5, new AelisGraphLayout.NodeSize(120, 44),
                6, new AelisGraphLayout.NodeSize(120, 44));
        var chainedDrawing = AelisGraphLayout.buildTree(graph, null, Set.of(), Set.of(), Set.of(),
                sizes, AelisGraphLayout.Orientation.VERTICAL, roles);
        var chainedScene = new AelisGraphScene(graph, chainedDrawing,
                new AelisGraphInteraction(AelisGraphLayout.CYCLE_SIDE_INSET), roles);
        assertTrue(chainedScene.box(1).y() >= chainedScene.box(0).y() + chainedScene.box(0).height() + 10);
        assertTrue(chainedScene.box(3).y() >= chainedScene.box(2).y() + chainedScene.box(2).height() + 10);
        assertTrue(chainedScene.box(2).y() > chainedScene.box(1).y(), "Downstream cycle layer sits below upstream cycle");

        // Merged 4-node SCC (bidirectional between 0 and 2): mains share top row, slim carriers sit underneath.
        var mergedEdges = new ArrayList<>(graph.edges());
        mergedEdges.add(new AelisPlanGraph.Edge(2, 0, false));
        var mergedGraph = new AelisPlanGraph(graph.keys(), mergedEdges, 0, true);
        var mergedRoles = AelisGraphCycleRoles.analyze(mergedGraph, preview);
        var drawing = AelisGraphLayout.buildTree(mergedGraph, null, Set.of(), Set.of(), Set.of(),
                sizes, AelisGraphLayout.Orientation.VERTICAL, mergedRoles);
        var scene = new AelisGraphScene(mergedGraph, drawing,
                new AelisGraphInteraction(AelisGraphLayout.CYCLE_SIDE_INSET), mergedRoles);

        var bEmber = scene.box(0);
        var bEmberDust = scene.box(1);
        var bFluix = scene.box(2);
        var bFluixDust = scene.box(3);
        assertNotNull(bEmber);
        assertNotNull(bEmberDust);
        assertNotNull(bFluix);
        assertNotNull(bFluixDust);

        assertEquals(bEmber.y(), bFluix.y(), 0.01, "Main catalytic cards should share top row");
        assertTrue(bFluix.x() >= bEmber.x() + bEmber.width() + 20, "Main cards should have horizontal catalyst gap");
        assertTrue(bEmberDust.y() >= bEmber.y() + bEmber.height() + 10, "Ember dust sits under Ember crystal");
        assertTrue(bFluixDust.y() >= bFluix.y() + bFluix.height() + 10, "Fluix dust sits under Fluix crystal");
        assertTrue(bEmberDust.x() >= bEmber.x() && bEmberDust.x() + bEmberDust.width() <= bEmber.x() + bEmber.width());
        assertTrue(bFluixDust.x() >= bFluix.x() && bFluixDust.x() + bFluixDust.width() <= bFluix.x() + bFluix.width());
    }

    private static IPatternDetails stubPattern(AEKey def, Map<AEKey, Long> inputs, Map<AEKey, Long> outputs) {
        var inArr = new IPatternDetails.IInput[inputs.size()];
        int idx = 0;
        for (var e : inputs.entrySet()) {
            var gs = new GenericStack(e.getKey(), e.getValue());
            inArr[idx++] = new IPatternDetails.IInput() {
                @Override public GenericStack[] getPossibleInputs() { return new GenericStack[] {gs}; }
                @Override public long getMultiplier() { return 1; }
                @Override public boolean isValid(AEKey input, Level level) { return gs.what().equals(input); }
                @Override public AEKey getRemainingKey(AEKey template) { return null; }
            };
        }
        var outList = outputs.entrySet().stream()
                .map(e -> new GenericStack(e.getKey(), e.getValue())).toList();
        return new IPatternDetails() {
            @Override public AEItemKey getDefinition() { return null; }
            @Override public IInput[] getInputs() { return inArr; }
            @Override public List<GenericStack> getOutputs() { return outList; }
        };
    }

    private static final class StubCyclicPlan implements ICraftingPlan, AelisCycleExecutionPlanCarrier {
        private final GenericStack output;
        private final boolean simulation;
        private final Map<IPatternDetails, Long> patterns;
        private AelisCycleExecutionPlan cycle;

        StubCyclicPlan(GenericStack output, boolean simulation,
                Map<IPatternDetails, Long> patterns, AelisCycleExecutionPlan cycle) {
            this.output = output;
            this.simulation = simulation;
            this.patterns = patterns;
            this.cycle = cycle;
        }

        @Override public GenericStack finalOutput() { return output; }
        @Override public long bytes() { return 1024; }
        @Override public boolean simulation() { return simulation; }
        @Override public boolean multiplePaths() { return false; }
        @Override public KeyCounter usedItems() { return new KeyCounter(); }
        @Override public KeyCounter emittedItems() { return new KeyCounter(); }
        @Override public KeyCounter missingItems() { return new KeyCounter(); }
        @Override public Map<IPatternDetails, Long> patternTimes() { return patterns; }
        @Override public AelisCycleExecutionPlan appliedenhancements$getCycleExecutionPlan() { return cycle; }
        @Override public void appliedenhancements$setCycleExecutionPlan(AelisCycleExecutionPlan plan) { cycle = plan; }
    }
}
