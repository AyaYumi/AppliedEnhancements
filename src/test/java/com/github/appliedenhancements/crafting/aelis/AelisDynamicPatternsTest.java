package com.github.appliedenhancements.crafting.aelis;

import static org.junit.jupiter.api.Assertions.*;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.crafting.ICraftingService;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.CraftBranchFailure;
import appeng.crafting.CraftingCalculation;
import appeng.crafting.CraftingTreeNode;
import appeng.crafting.CraftingTreeProcess;
import appeng.crafting.execution.InputTemplate;
import appeng.crafting.inv.CraftingSimulationState;
import appeng.crafting.inv.ICraftingInventory;
import com.appliedenhancements.test.TestAEKey;
import com.github.appliedenhancements.integration.ae2.AelisCraftingTreeNodeBridge;
import com.github.appliedenhancements.integration.ae2.AelisCraftingTreeProcessBridge;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

/** Verifies AppliedE-style dynamic request-mutating pattern compatibility. */
class AelisDynamicPatternsTest {
    @Test
    void observedPatternSemanticsRejectsDynamicRequestPatterns() {
        var dynamic = new DynamicTransmutationPattern(new TestAEKey("diamond", AEKeyType.items()), 1);
        assertTrue(AelisDynamicPatterns.isDynamicRequestPattern(dynamic));
        assertNull(AelisObservedPatternSemantics.captureStable(dynamic));
    }

    @Test
    void staticTierConversionPatternRemainsStableAndCompilable() {
        var emc = new TestAEKey("emc_t1", AEKeyType.items());
        var emc2 = new TestAEKey("emc_t2", AEKeyType.items());
        var tierPattern = new StaticPattern(emc, 1_000_000_000_000L, emc2, 1L);
        assertFalse(AelisDynamicPatterns.isDynamicRequestPattern(tierPattern));
        assertNotNull(AelisObservedPatternSemantics.captureStable(tierPattern));
    }

    @Test
    void compilerMarksSingleDynamicPatternAsBoundaryWithoutCallingBuildChildPatterns() throws Exception {
        var diamond = new TestAEKey("diamond", AEKeyType.items());
        var dynamicPattern = new DynamicTransmutationPattern(diamond, 1);
        var service = craftingService(Map.of(diamond, List.of(dynamicPattern)));

        FakeNode root = allocate(FakeNode.class);
        root.key = diamond;
        root.amount = 1;
        root.failOnBuildBeforeRequest = true;

        Object compiler = newCompiler(service);
        Method compile = compiler.getClass().getDeclaredMethod("compile", CraftingTreeNode.class);
        compile.setAccessible(true);
        Object graph = compile.invoke(compiler, root);

        assertEquals(0, root.buildChildPatternsCalls,
                "Compiler must not call buildChildPatterns() on dynamic request patterns");
        assertTrue((boolean) fieldValue(compiler, "sawDynamicRequestPattern"));

        @SuppressWarnings("unchecked")
        List<Object> nodes = (List<Object>) fieldValue(graph, "nodes");
        assertEquals(1, nodes.size());
        Object nodeModel = nodes.getFirst();
        assertTrue((boolean) fieldValue(nodeModel, "barrier"));
        String reason = (String) fieldValue(nodeModel, "barrierReason");
        assertTrue(AelisDynamicPatterns.isSingleDynamicRequestBoundary(reason), reason);
        assertTrue(AelisDynamicPatterns.isDynamicRequestBoundary(reason), reason);
    }

    @Test
    void compilerMarksMultiCandidateDynamicPatternAsMultiBoundaryWithoutBuilding() throws Exception {
        var diamond = new TestAEKey("diamond", AEKeyType.items());
        var raw = new TestAEKey("coal", AEKeyType.items());
        var normalPattern = new StaticPattern(diamond, 1, raw, 1);
        var dynamicPattern = new DynamicTransmutationPattern(diamond, 1);
        var service = craftingService(Map.of(diamond, List.of(normalPattern, dynamicPattern)));

        FakeNode root = allocate(FakeNode.class);
        root.key = diamond;
        root.amount = 1;
        root.failOnBuildBeforeRequest = true;

        Object compiler = newCompiler(service);
        Method compile = compiler.getClass().getDeclaredMethod("compile", CraftingTreeNode.class);
        compile.setAccessible(true);
        Object graph = compile.invoke(compiler, root);

        assertEquals(0, root.buildChildPatternsCalls);
        @SuppressWarnings("unchecked")
        List<Object> nodes = (List<Object>) fieldValue(graph, "nodes");
        String reason = (String) fieldValue(nodes.getFirst(), "barrierReason");
        assertFalse(AelisDynamicPatterns.isSingleDynamicRequestBoundary(reason), reason);
        assertTrue(AelisDynamicPatterns.isDynamicRequestBoundary(reason), reason);
        assertTrue(AelisDynamicPatterns.requiresNativeFallback(null, reason, service, root));
    }

    @Test
    void singleDynamicBoundaryExecutesLargeAmountsViaNativeRequestAndClearsStaleProcesses() throws Exception {
        var diamond = new TestAEKey("diamond", AEKeyType.items());
        var dynamicPattern = new DynamicTransmutationPattern(diamond, 1);
        var service = craftingService(Map.of(diamond, List.of(dynamicPattern)));

        FakeNode root = allocate(FakeNode.class);
        root.key = diamond;
        root.amount = 1;
        root.nativeRequests = new ArrayList<>();
        // Simulate a stale process left over from an earlier CRAFT_LESS attempt.
        FakeProcess staleProcess = allocate(FakeProcess.class);
        staleProcess.pattern = new DynamicTransmutationPattern(diamond, 500_000L);
        root.processes = new ArrayList<>(List.of(staleProcess));

        Object compiler = newCompiler(service);
        Method compile = compiler.getClass().getDeclaredMethod("compile", CraftingTreeNode.class);
        compile.setAccessible(true);
        Object graph = compile.invoke(compiler, root);
        @SuppressWarnings("unchecked")
        Object nodeModel = ((List<Object>) fieldValue(graph, "nodes")).getFirst();

        Method executeBoundary = AelisPlanner.class.getDeclaredMethod(
                "executeNativeBoundary",
                Class.forName(AelisPlanner.class.getName() + "$Node"),
                CraftingSimulationState.class,
                long.class);
        executeBoundary.setAccessible(true);
        // Must exceed MAX_LINEAR_NATIVE_BOUNDARY_ITEMS (8_192L) without falling back.
        executeBoundary.invoke(null, nodeModel, null, 100_000L);

        assertNull(root.processes, "Stale dynamic processes must be cleared before native request");
        assertEquals(List.of(100_000L), root.nativeRequests);
    }

    @Test
    void clearBuiltDynamicRequestProcessesClearsNestedDynamicNodes() throws Exception {
        var rootKey = new TestAEKey("alloy", AEKeyType.items());
        var leafKey = new TestAEKey("diamond", AEKeyType.items());

        FakeNode root = allocate(FakeNode.class);
        root.key = rootKey;
        FakeNode leaf = allocate(FakeNode.class);
        leaf.key = leafKey;

        FakeProcess leafProcess = allocate(FakeProcess.class);
        leafProcess.pattern = new DynamicTransmutationPattern(leafKey, 64L);
        leafProcess.children = Map.of();
        leaf.processes = new ArrayList<>(List.of(leafProcess));

        FakeProcess rootProcess = allocate(FakeProcess.class);
        rootProcess.pattern = new StaticPattern(rootKey, 1, leafKey, 2);
        rootProcess.children = Map.of(leaf, 2L);
        root.processes = new ArrayList<>(List.of(rootProcess));

        AelisDynamicPatterns.clearBuiltDynamicRequestProcesses(root);

        assertNotNull(root.processes, "Static parent processes should remain cached");
        assertNull(leaf.processes, "Dynamic child processes must be reset to null");
    }

    @Test
    void compatibilityExecutorSkipsZeroAmountInputNodesLikeVanillaAe2() throws Exception {
        var emcKey = new TestAEKey("emc", AEKeyType.items());
        FakeNode zeroNode = allocate(FakeNode.class);
        zeroNode.key = emcKey;
        zeroNode.amount = 0L;
        zeroNode.failOnBuildBeforeRequest = true;
        zeroNode.job = newFakeCalculation(null);

        var parentInv = new RecordingSimulationState();

        assertDoesNotThrow(() -> AelisCompatibilityExecutor.request(zeroNode, parentInv, 1L, null));
        assertEquals(0, zeroNode.buildChildPatternsCalls);
    }

    @Test
    void compatibilityExecutorDelegatesDynamicRequestNodeToNativeRequest() throws Exception {
        var diamond = new TestAEKey("diamond", AEKeyType.items());
        var dynamicPattern = new DynamicTransmutationPattern(diamond, 1);
        var service = craftingService(Map.of(diamond, List.of(dynamicPattern)));

        FakeNode node = allocate(FakeNode.class);
        node.key = diamond;
        node.amount = 1L;
        node.failOnBuildBeforeRequest = true;
        node.nativeRequests = new ArrayList<>();
        node.job = newFakeCalculation(service);
        FakeProcess stale = allocate(FakeProcess.class);
        stale.pattern = new DynamicTransmutationPattern(diamond, 999L);
        node.processes = new ArrayList<>(List.of(stale));

        var parentInv = new RecordingSimulationState();

        AelisCompatibilityExecutor.request(node, parentInv, 42L, null);

        assertEquals(0, node.buildChildPatternsCalls);
        assertNull(node.processes, "Stale dynamic process should be cleared before native request");
        assertEquals(List.of(42L), node.nativeRequests);
    }

    private static FakeCalculation newFakeCalculation(ICraftingService service) throws Exception {
        FakeCalculation calc = allocate(FakeCalculation.class);
        calc.service = service;
        calc.missing = new KeyCounter();
        return calc;
    }

    private static Object newCompiler(ICraftingService service) throws Exception {
        Class<?> compilerClass = Class.forName(AelisPlanner.class.getName() + "$Compiler");
        var ctor = compilerClass.getDeclaredConstructor(
                int.class, long.class, AelisPlanner.PauseCheckpoint.class,
                java.util.Set.class, AelisPlanner.ProgressSink.class, ICraftingService.class);
        ctor.setAccessible(true);
        return ctor.newInstance(
                1024,
                System.nanoTime() + 5_000_000_000L,
                (AelisPlanner.PauseCheckpoint) () -> {},
                java.util.Set.of(),
                AelisPlanner.ProgressSink.NONE,
                service);
    }

    private static ICraftingService craftingService(Map<AEKey, Collection<IPatternDetails>> patterns) {
        return (ICraftingService) Proxy.newProxyInstance(
                ICraftingService.class.getClassLoader(),
                new Class<?>[]{ICraftingService.class},
                (proxy, method, args) -> {
                    if ("getCraftingFor".equals(method.getName()) && args != null && args.length == 1) {
                        return patterns.getOrDefault(args[0], List.of());
                    }
                    if ("equals".equals(method.getName())) return proxy == args[0];
                    if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
                    if ("toString".equals(method.getName())) return "FakeCraftingService";
                    return null;
                });
    }

    private static final class DynamicTransmutationPattern
            implements IPatternDetails, AelisDynamicPatterns.DynamicRequestPattern {
        final AEKey output;
        final long amount;

        DynamicTransmutationPattern(AEKey output, long amount) {
            this.output = output;
            this.amount = amount;
        }

        @Override public AEItemKey getDefinition() { return null; }
        @Override public List<GenericStack> getOutputs() { return List.of(new GenericStack(output, amount)); }
        @Override public IInput[] getInputs() { return new IInput[0]; }
    }

    private static final class StaticPattern implements IPatternDetails {
        final AEKey output;
        final long outputAmount;
        final AEKey input;
        final long inputAmount;

        StaticPattern(AEKey output, long outputAmount, AEKey input, long inputAmount) {
            this.output = output;
            this.outputAmount = outputAmount;
            this.input = input;
            this.inputAmount = inputAmount;
        }

        @Override public AEItemKey getDefinition() { return null; }
        @Override public List<GenericStack> getOutputs() { return List.of(new GenericStack(output, outputAmount)); }
        @Override public IInput[] getInputs() {
            return new IInput[]{new IInput() {
                @Override public GenericStack[] getPossibleInputs() {
                    return new GenericStack[]{new GenericStack(input, inputAmount)};
                }
                @Override public long getMultiplier() { return 1; }
                @Override public boolean isValid(AEKey key, Level level) { return input.equals(key); }
                @Override public AEKey getRemainingKey(AEKey key) { return null; }
            }};
        }
    }

    private static final class FakeCalculation extends CraftingCalculation
            implements AelisTreeTraversal.Calculation {
        ICraftingService service;
        KeyCounter missing;
        private FakeCalculation() { super(null, null, null, null, null); }
        @Override public KeyCounter getMissingItems() { return missing; }
        @Override public void aelis$compatibilityStep() {}
        @Override public java.util.Set<AEKey> aelis$patternMisses(ICraftingService service) { return null; }
        @Override public boolean aelis$mayHaveTearCard(Object network, java.util.function.BooleanSupplier inspect) { return false; }
        @Override public ICraftingService aelis$craftingService() { return service; }
    }

    private static final class RecordingSimulationState extends CraftingSimulationState {
        final AtomicLong stackBytesCalls = new AtomicLong();
        RecordingSimulationState() { super(); }
        @Override protected long simulateExtractParent(AEKey what, long amount) { return 0; }
        @Override protected Iterable<AEKey> findFuzzyParent(AEKey input) { return List.of(); }
        @Override public void applyDiff(CraftingSimulationState parent) {}
        @Override public void addStackBytes(AEKey key, long amount, long multiplier) {
            stackBytesCalls.incrementAndGet();
        }
    }

    private static final class FakeNode extends CraftingTreeNode implements AelisCraftingTreeNodeBridge {
        CraftingCalculation job;
        AEKey key;
        long amount;
        ArrayList<CraftingTreeProcess> processes;
        boolean failOnBuildBeforeRequest;
        int buildChildPatternsCalls;
        List<Long> nativeRequests;

        private FakeNode() { super(null, null, null, 1, null, 0); }
        @Override public CraftingCalculation molecularmanipulator$getJob() { return job; }
        @Override public AEKey molecularmanipulator$getWhat() { return key; }
        @Override public long molecularmanipulator$getAmount() { return amount; }
        @Override public IPatternDetails.IInput molecularmanipulator$getParentInput() { return null; }
        @Override public Level molecularmanipulator$getLevel() { return null; }
        @Override public boolean molecularmanipulator$canEmit() { return false; }
        @Override public ArrayList<CraftingTreeProcess> molecularmanipulator$getProcesses() { return processes; }
        @Override public void aelis$setProcesses(ArrayList<CraftingTreeProcess> processes) { this.processes = processes; }
        @Override public void molecularmanipulator$buildChildPatterns() {
            buildChildPatternsCalls++;
            if (failOnBuildBeforeRequest) {
                fail("buildChildPatterns() must not be called before native request() on dynamic pattern");
            }
        }
        @Override public Iterable<InputTemplate> molecularmanipulator$getValidItemTemplates(ICraftingInventory inventory) {
            return List.of();
        }
        @Override public void molecularmanipulator$request(
                CraftingSimulationState inventory, long requestedAmount, KeyCounter containerItems) {
            fail("Dynamic request boundary must invoke aelis$nativeRequest(), not compatibility executor");
        }
        @Override public void aelis$nativeRequest(
                CraftingSimulationState inventory, long requestedAmount, KeyCounter containerItems)
                throws CraftBranchFailure, InterruptedException {
            if (nativeRequests != null) nativeRequests.add(requestedAmount);
        }
    }

    private static final class FakeProcess extends CraftingTreeProcess implements AelisCraftingTreeProcessBridge {
        IPatternDetails pattern;
        Map<CraftingTreeNode, Long> children = Map.of();
        boolean possible = true;

        private FakeProcess() { super(null, null, null, null); }
        @Override public IPatternDetails molecularmanipulator$getDetails() { return pattern; }
        @Override public Map<CraftingTreeNode, Long> molecularmanipulator$getChildNodes() { return children; }
        @Override public boolean molecularmanipulator$hasContainerItems() { return false; }
        @Override public boolean molecularmanipulator$limitsQuantity() { return false; }
        @Override public boolean molecularmanipulator$isPossible() { return possible; }
        @Override public void molecularmanipulator$setPossible(boolean value) { possible = value; }
        @Override public boolean molecularmanipulator$hasMultiplePaths() { return false; }
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return type.cast(((Unsafe) field.get(null)).allocateInstance(type));
    }

    private static Object fieldValue(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }
}
