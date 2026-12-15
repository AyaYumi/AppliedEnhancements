package com.github.appliedenhancements.crafting.aelis;

import static org.junit.jupiter.api.Assertions.*;

import appeng.api.crafting.IPatternDetails;
import appeng.api.networking.crafting.ICraftingService;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.CraftingCalculation;
import appeng.crafting.CraftingTreeNode;
import appeng.crafting.CraftingTreeProcess;
import appeng.crafting.execution.InputTemplate;
import appeng.crafting.inv.CraftingSimulationState;
import appeng.crafting.inv.ICraftingInventory;
import com.appliedenhancements.Config;
import com.appliedenhancements.api.AelisCycleExecutionPlan;
import com.appliedenhancements.api.AelisCycleRuntimeController;
import com.appliedenhancements.api.AelisCycleSeedPolicy;
import com.appliedenhancements.runtime.AelisCycleExecutionNbt;
import com.github.appliedenhancements.integration.ae2.AelisCraftingTreeNodeBridge;
import com.github.appliedenhancements.integration.ae2.AelisCraftingTreeProcessBridge;
import com.github.appliedenhancements.integration.ae2.AelisCalculationPath;
import com.github.appliedenhancements.network.CraftingCalculationPathPayload;
import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.concurrent.SynchronizedConfig;
import com.electronwill.nightconfig.toml.TomlFormat;
import java.lang.reflect.*;
import java.math.BigInteger;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.Tag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.fml.config.IConfigSpec;
import net.neoforged.fml.config.ModConfig;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import sun.misc.Unsafe;

class AelisExactCyclicPlanningTest {
    @BeforeAll static void bootstrap() throws Exception {
        net.neoforged.fml.loading.LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var keys = new net.minecraft.core.MappedRegistry<appeng.api.stacks.AEKeyType>(
                appeng.api.stacks.AEKeyType.REGISTRY_KEY, com.mojang.serialization.Lifecycle.stable());
        appeng.api.stacks.AEKeyTypesInternal.setRegistry(keys);
        appeng.api.stacks.AEKeyTypesInternal.register(appeng.api.stacks.AEKeyType.items());
        appeng.api.stacks.AEKeyTypesInternal.register(appeng.api.stacks.AEKeyType.fluids());
        keys.freeze();
        // The standalone fixture has no AE2 item-registration event. Its codec
        // only needs a bound missing-content sentinel distinct from these test items.
        var sentinel = net.neoforged.neoforge.registries.DeferredHolder.class.getDeclaredField("holder");
        sentinel.setAccessible(true);
        sentinel.set(appeng.core.definitions.AEItems.MISSING_CONTENT.holder(),
                BuiltInRegistries.ITEM.wrapAsHolder(Items.BARRIER));
    }

    @AfterEach void unloadConfig() { Config.SPEC.acceptConfig(null); }

    @ParameterizedTest
    @ValueSource(ints = {33220, 34000, 65535})
    void sixteenCompressionLevelsRoundTripWithExactAmounts(int exponent) throws Exception {
        var output = BigInteger.TEN.pow(exponent);
        var amount = output;
        var storageBytes = BigInteger.ZERO;
        var crafted = new LinkedHashMap<AEKey, BigInteger>();
        var items = BuiltInRegistries.ITEM.stream().filter(item -> item != Items.AIR).iterator();
        for (int level = 16; level > 0; level--) {
            crafted.put(AEItemKey.of(items.next()), amount);
            storageBytes = storageBytes.add(amount);
            amount = amount.multiply(BigInteger.valueOf(9));
        }
        var payload = new CraftingCalculationPathPayload(42, AelisCalculationPath.AELIS,
                Map.of(), crafted, Map.of(AEItemKey.of(items.next()), amount), Map.of(), storageBytes, output);
        assertEquals(payload, roundTrip(payload));
    }

    private static CraftingCalculationPathPayload roundTrip(CraftingCalculationPathPayload payload) throws Exception {
        var registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        // NeoForge's registry setup event normally enables item ID synchronization.
        // Enable it just for this standalone packet round trip, then restore it.
        var setSync = net.neoforged.neoforge.registries.BaseMappedRegistry.class
                .getDeclaredMethod("setSync", boolean.class);
        setSync.setAccessible(true);
        boolean wasSynced = BuiltInRegistries.ITEM.doesSync();
        setSync.invoke(BuiltInRegistries.ITEM, true);
        var buffer = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), registries,
                net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
        try {
            var codec = CraftingCalculationPathPayload.STREAM_CODEC;
            codec.encode(buffer, payload);
            var decoded = codec.decode(buffer);
            assertEquals(0, buffer.readableBytes());
            return decoded;
        } finally {
            buffer.release();
            setSync.invoke(BuiltInRegistries.ITEM, wasSynced);
        }
    }

    @Test void exactCyclicAmountsReachClientRowsAndTooltipsWithoutClampingOrMixingOrdinaryWork() throws Exception {
        AEKey key = AEItemKey.of(Items.EMERALD);
        var cyclic = new BigInteger("44444444444444444444448");
        var crafted = cyclic.multiply(BigInteger.TWO).add(BigInteger.valueOf(17));
        var payload = new CraftingCalculationPathPayload(42, AelisCalculationPath.AELIS,
                Map.of(key, Long.MAX_VALUE), Map.of(key, crafted), Map.of(), Map.of(), null, null, Map.of(key, cyclic));
        var decoded = roundTrip(payload);
        assertEquals(payload, decoded);
        var menu = new com.appliedenhancements.mixin.CraftConfirmMenuMixin() {};
        menu.appliedenhancements$setCyclicCraftAmounts(decoded.cyclicCraftAmounts());
        menu.appliedenhancements$setBigIntegerCyclicCraftAmounts(decoded.bigIntegerCyclicCraftAmounts());
        menu.appliedenhancements$setBigIntegerCraftAmounts(decoded.bigIntegerCraftAmounts());
        assertEquals(cyclic, menu.appliedenhancements$getBigIntegerCyclicCraftAmounts().get(key));
        assertEquals(crafted, menu.appliedenhancements$getBigIntegerCraftAmounts().get(key));
        var amount = menu.appliedenhancements$getBigIntegerCyclicCraftAmounts().get(key);
        assertEquals("44.4Z", com.appliedenhancements.client.CraftingPlanAmountFormatter.format(
                key, amount, appeng.api.stacks.AmountFormat.SLOT));
        assertEquals("44,444,444,444,444,444,444,448", com.appliedenhancements.client.CraftingPlanAmountFormatter.format(
                key, amount, appeng.api.stacks.AmountFormat.FULL));
        var snapshot = menu.appliedenhancements$getBigIntegerCyclicCraftAmounts();
        assertSame(snapshot, menu.appliedenhancements$getBigIntegerCyclicCraftAmounts());
        menu.appliedenhancements$setCyclicCraftAmounts(Map.of(key, 7L));
        menu.appliedenhancements$setBigIntegerCyclicCraftAmounts(Map.of());
        assertEquals(BigInteger.valueOf(7), menu.appliedenhancements$getBigIntegerCyclicCraftAmounts().get(key));
        assertEquals(cyclic, snapshot.get(key));
    }

    @Test void cycleDemandUsesTheExactRequestInsteadOfItsSaturatedLongProjection() throws Exception {
        loadConfig(AelisCycleSeedPolicy.PRESERVE_MINIMUM);
        var request = new com.appliedenhancements.api.AelisExactRequest(BigInteger.TEN.pow(25));
        try (var scope = new com.appliedenhancements.runtime.ExactRequestScope(request)) {
            assertEquals(request.amount().multiply(BigInteger.TWO), invoke("cyclicRequestedItems", 2L, request.projection()));
        }
        assertEquals(BigInteger.valueOf(10_000_000_000L), invoke("cyclicRequestedItems", 1L, 10_000_000_000L));
    }

    @ParameterizedTest
    @EnumSource(AelisCycleSeedPolicy.class)
    void globalAndLocalCyclesKeepExactFiringsAndNeedOnlyOneStartupSeed(AelisCycleSeedPolicy policy)
            throws Exception {
        loadConfig(policy);
        AEKey seed = AEItemKey.of(Items.EMERALD);
        var pattern = pattern(seed);
        var candidate = candidate(pattern);
        var variants = Map.of(seed, List.of(new AelisCyclicDemandSolver.Variant<>(
                candidate, seed, BigInteger.TWO,
                List.of(new AelisCyclicDemandSolver.Input<>(seed, BigInteger.ONE)))));
        var demand = BigInteger.TEN.pow(25);
        var limits = new AelisCyclicDemandSolver.Limits(256, 1_000_000,
                System.nanoTime() + TimeUnit.SECONDS.toNanos(5), true);
        Object global = invoke("solveGlobalCyclePlan", variants, seed, demand, Map.of(seed, BigInteger.ONE), limits);
        Object local = invoke("solveLocalCyclePlan", new AelisCyclicRegionDetector.Region<>(Set.of(seed), variants),
                seed, demand, Map.of(seed, BigInteger.ONE), limits);
        for (var preserved : List.of(global, local)) {
            assertEquals(true, property(preserved, "converged"));
            var result = property(preserved, "result");
            assertEquals(true, property(result, "solved"),
                    (preserved == global ? "global: " : "local: ") + property(result, "failure"));
            var plan = property(result, "plan");
            var missing = property(plan, preserved == global ? "missing" : "missingSeeds");
            assertEquals(Map.of(), missing);
            var runtimePlan = (AelisCycleExecutionPlan) property(preserved, "executionPlan");
            assertEquals(1, runtimePlan.steps().size());
            var crafts = policy == AelisCycleSeedPolicy.PRESERVE_MINIMUM ? demand : demand.subtract(BigInteger.ONE);
            assertEquals(crafts, runtimePlan.steps().getFirst().exactCrafts());
            assertEquals(Map.of(candidate, crafts), property(plan, "firings"));
            assertEquals(Map.of(seed, 1L), runtimePlan.minimumSeeds());
            assertEquals(Long.MAX_VALUE, runtimePlan.steps().getFirst().crafts());
        }
    }

    @ParameterizedTest
    @EnumSource(AelisCycleSeedPolicy.class)
    @SuppressWarnings("unchecked") // CompiledCandidate is private; the preserved plan's key type is AEKey.
    void competingCrystalPatternsDeliverOrderFromReservedStock(AelisCycleSeedPolicy policy) throws Exception {
        loadConfig(policy);
        var loop = new CrystalLoop();
        var stock = Map.<AEKey, BigInteger>of(loop.normal, BigInteger.valueOf(128), loop.dust, BigInteger.valueOf(64),
                loop.water, BigInteger.valueOf(Long.MAX_VALUE));
        var global = loop.solve(stock, false);
        var globalPlan = (AelisCyclicDemandSolver.Plan<AEKey, ?>) property(property(global, "result"), "plan");
        assertEquals(Map.of(), globalPlan.missing(), "global plan");
        loop.replay(global, globalPlan.requiredAvailable(), stock, policy);

        var local = loop.solve(stock, true);
        var localPlan = (AelisCyclicRegionSolver.Plan<AEKey, ?>) property(property(local, "result"), "plan");
        assertEquals(Map.of(), localPlan.missingSeeds(), "local region");
        // The local path delegates water to the parent instead of reserving it as a cyclic seed.
        assertEquals(Set.of(loop.water), localPlan.externalDemands().keySet());
        var localReserved = new HashMap<>(localPlan.requiredAvailable());
        localReserved.put(loop.water, localPlan.externalDemands().get(loop.water));
        loop.replay(local, localReserved, stock, policy);

        var scarce = new HashMap<>(stock);
        scarce.put(loop.water, globalPlan.requiredAvailable().get(loop.water).subtract(BigInteger.ONE));
        var shortResult = property(loop.solve(scarce, false), "result");
        var shortPlan = (AelisCyclicDemandSolver.Plan<?, ?>) property(shortResult, "plan");
        assertEquals(Map.of(loop.water, BigInteger.ONE), shortPlan.missing(), "one mB is genuinely missing");
    }

    private static final class CrystalLoop {
        // Distinct registered items stand in for the three AE2 materials in the standalone fixture.
        final AEItemKey normal = AEItemKey.of(Items.QUARTZ), dust = AEItemKey.of(Items.REDSTONE),
                charged = AEItemKey.of(Items.AMETHYST_SHARD);
        final AEKey water = AEFluidKey.of(Fluids.WATER);
        final BigInteger order = BigInteger.valueOf(1024);
        final Map<AEKey, List<AelisCyclicDemandSolver.Variant<AEKey, Object>>> variants = new LinkedHashMap<>();
        final Map<AEKey, IPatternDetails> recipes = new HashMap<>();

        CrystalLoop() throws Exception {
            add(dust, 1, input(normal, 1));
            add(charged, 64, input(normal, 64), input(water, 1000));
            add(normal, 64, input(charged, 16), input(dust, 16), input(water, 500));
        }

        private void add(AEItemKey output, int amount, IPatternDetails.IInput... inputs) throws Exception {
            var details = pattern(output, new GenericStack(output, amount), inputs);
            recipes.put(details.getDefinition(), details);
            var ingredients = Arrays.stream(inputs).map(input -> {
                var stack = input.getPossibleInputs()[0];
                return new AelisCyclicDemandSolver.Input<>(stack.what(),
                        BigInteger.valueOf(stack.amount() * input.getMultiplier()));
            }).toList();
            variants.put(output, List.of(new AelisCyclicDemandSolver.Variant<>(candidate(details),
                    output, BigInteger.valueOf(amount), ingredients)));
        }

        Object solve(Map<AEKey, BigInteger> stock, boolean local) throws Exception {
            var limits = new AelisCyclicDemandSolver.Limits(256, 1_000_000,
                    System.nanoTime() + TimeUnit.SECONDS.toNanos(5), true);
            var preserved = local ? invoke("solveLocalCyclePlan", new AelisCyclicRegionDetector.Region<>(
                    variants.keySet(), variants), charged, order, stock, limits)
                    : invoke("solveGlobalCyclePlan", variants, charged, order, stock, limits);
            assertEquals(true, property(preserved, "converged"));
            var result = property(preserved, "result");
            assertEquals(true, property(result, "solved"), String.valueOf(property(result, "failure")));
            return preserved;
        }

        void replay(Object preserved, Map<AEKey, BigInteger> reserved, Map<AEKey, BigInteger> stock,
                AelisCycleSeedPolicy policy) throws Exception {
            var balance = new HashMap<>(reserved);
            reserved.forEach((key, amount) -> assertTrue(amount.compareTo(stock.getOrDefault(key, BigInteger.ZERO)) <= 0,
                    () -> "Cannot reserve " + amount + " of " + key));
            var plan = (AelisCycleExecutionPlan) property(preserved, "executionPlan");
            assertNotNull(plan);
            assertEquals(policy, plan.seedPolicy());
            var cpu = AelisCycleRuntimeController.withCyclePhase(plan);
            while (!cpu.isComplete()) {
                var step = cpu.currentStep().orElseThrow();
                var recipe = recipes.get(step.patternDefinition());
                assertNotNull(recipe, "Unknown CPU pattern");
                // No recipe consumes its own output, so checking the whole consecutive batch is exact.
                var crafts = cpu.exactRemainingCrafts();
                for (var input : recipe.getInputs()) {
                    var stack = input.getPossibleInputs()[0];
                    var cost = crafts.multiply(BigInteger.valueOf(stack.amount() * input.getMultiplier()));
                    assertTrue(balance.merge(stack.what(), cost.negate(), BigInteger::add).signum() >= 0,
                            () -> "Unfunded " + stack.what() + " at CPU step " + step);
                }
                cpu.patternDispatched(step.patternDefinition(), crafts);
                for (var output : recipe.getOutputs()) {
                    var produced = crafts.multiply(BigInteger.valueOf(output.amount()));
                    balance.merge(output.what(), produced, BigInteger::add);
                    cpu.recordReturned(output.what(), produced);
                }
            }
            assertEquals(BigInteger.ZERO, balance.get(water), "reserve exactly the water used by the CPU");
            assertTrue(balance.merge(charged, order.negate(), BigInteger::add).signum() >= 0, "deliver 1024 charged");
            assertFalse(plan.minimumSeeds().isEmpty(), "this loop cannot start without stock");
            for (var seed : plan.minimumSeeds().entrySet()) {
                long floor = policy == AelisCycleSeedPolicy.PRESERVE_MINIMUM ? seed.getValue() : 0;
                assertEquals(floor, cpu.requiredRetainedAmount(seed.getKey()));
                assertTrue(balance.getOrDefault(seed.getKey(), BigInteger.ZERO).compareTo(BigInteger.valueOf(floor)) >= 0,
                        () -> "Delivery consumed retained " + seed.getKey());
            }
            if (policy == AelisCycleSeedPolicy.MAX_THROUGHPUT) {
                assertEquals(Map.of(), property(preserved, "retainedSeeds"));
            }
        }
    }

    @Test void recursionHiddenConsumablePlansItsChainAndReportsOnlyTheRawShortfall() throws Exception {
        loadConfig(AelisCycleSeedPolicy.PRESERVE_MINIMUM);
        var tree = new HiddenConsumableTree();
        var stock = Map.<AEKey, BigInteger>of(tree.diamond, BigInteger.ONE, tree.powder, BigInteger.valueOf(3),
                tree.rod, BigInteger.ONE, tree.raw, BigInteger.valueOf(5));
        var plan = tree.plan(stock);
        assertEquals(Map.of(tree.raw, BigInteger.valueOf(39)), plan.missing());
        // 67 rod crafts supply 134 powder. The third stocked powder can stay in ME.
        assertEquals(Map.of(tree.diamond, BigInteger.ONE, tree.powder, BigInteger.TWO,
                tree.rod, BigInteger.ONE, tree.raw, BigInteger.valueOf(5)), plan.requiredAvailable());
        assertEquals(BigInteger.valueOf(136), plan.demands().get(tree.powder));
        assertFalse(plan.surplus().containsKey(tree.powder));
        assertEquals(Map.of(tree.diamond, BigInteger.ONE), plan.minimumSeeds());
        assertEquals(Map.of(tree.order, 17L, tree.diamond, 34L, tree.shard, 17L,
                tree.powder, 67L, tree.rod, 22L), tree.crafts(plan));
        for (var step : plan.executionSchedule()) {
            assertTrue(Set.of(tree.diamond, tree.shard).contains(tree.product(step.id())));
        }
        var enough = new HashMap<>(stock);
        enough.put(tree.raw, BigInteger.valueOf(44));
        assertTrue(tree.plan(enough).missing().isEmpty());
    }

    @Test void stockedRecursionHiddenConsumableSkipsItsEntireSupplyChain() throws Exception {
        loadConfig(AelisCycleSeedPolicy.PRESERVE_MINIMUM);
        var tree = new HiddenConsumableTree();
        var stock = Map.<AEKey, BigInteger>of(tree.diamond, BigInteger.ONE, tree.powder, BigInteger.valueOf(136));
        var plan = tree.plan(stock);
        assertTrue(plan.missing().isEmpty());
        assertEquals(stock, plan.requiredAvailable());
        assertEquals(Map.of(tree.order, 17L, tree.diamond, 34L, tree.shard, 17L), tree.crafts(plan));
    }

    @Test void craftingTheConsumableStillRequiresARealStartupSeed() throws Exception {
        loadConfig(AelisCycleSeedPolicy.PRESERVE_MINIMUM);
        var tree = new HiddenConsumableTree();
        var plan = tree.plan(Map.of(tree.raw, BigInteger.valueOf(46)));
        assertEquals(1, plan.missing().size());
        var missing = plan.missing().entrySet().iterator().next();
        assertTrue(Set.of(tree.diamond, tree.shard).contains(missing.getKey()));
        assertEquals(BigInteger.ONE, missing.getValue());
        assertEquals(68L, tree.crafts(plan).get(tree.powder));
    }

    /** An actual compiler input with one deliberately pruned process. Only the Mixin bridges are test doubles. */
    private static final class HiddenConsumableTree {
        final AEItemKey order = AEItemKey.of(Items.GOLD_INGOT), diamond = AEItemKey.of(Items.DIAMOND),
                shard = AEItemKey.of(Items.AMETHYST_SHARD), powder = AEItemKey.of(Items.BLAZE_POWDER),
                rod = AEItemKey.of(Items.BLAZE_ROD), raw = AEItemKey.of(Items.COAL);
        final Map<AEKey, List<IPatternDetails>> network = new HashMap<>();
        final Object variants;
        final Level level = allocate(net.minecraft.server.level.ServerLevel.class);

        HiddenConsumableTree() throws Exception {
            var root = node(order, null);
            var makeOrder = pattern(root, 1, false, input(diamond, 1));
            var makeDiamond = pattern(makeOrder.child(0), 1, false, input(shard, 1));
            var grow = pattern(makeDiamond.child(0), 2, true, input(diamond, 1), input(powder, 8));
            var makePowder = pattern(grow.child(1), 2, false, input(rod, 1));
            pattern(makePowder.child(0), 3, false, input(raw, 2));

            var service = (ICraftingService) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{ICraftingService.class}, (proxy, method, args) -> {
                        if (method.getName().equals("getCraftingFor")) return network.getOrDefault(args[0], List.of());
                        throw new AssertionError(method.getName());
                    });
            var constructor = Class.forName(AelisPlanner.class.getName() + "$Compiler").getDeclaredConstructors()[0];
            constructor.setAccessible(true);
            AelisPlanner.PauseCheckpoint checkpoint = () -> {};
            var compiler = constructor.newInstance(256, Long.MAX_VALUE, checkpoint, Set.of(),
                    AelisPlanner.ProgressSink.NONE, service);
            var compile = compiler.getClass().getDeclaredMethod("compile", CraftingTreeNode.class);
            compile.setAccessible(true);
            variants = invoke("buildGlobalCyclicVariants", compile.invoke(compiler, root), null, checkpoint);
            assertNotNull(variants);
        }

        @SuppressWarnings("unchecked")
        AelisCyclicDemandSolver.Plan<AEKey, Object> plan(Map<AEKey, BigInteger> stock) throws Exception {
            var limits = new AelisCyclicDemandSolver.Limits(256, 1_000_000,
                    System.nanoTime() + TimeUnit.SECONDS.toNanos(5), true);
            var preserved = invoke("solveGlobalCyclePlan", variants, order, BigInteger.valueOf(17), stock, limits);
            assertEquals(true, property(preserved, "converged"));
            return (AelisCyclicDemandSolver.Plan<AEKey, Object>) property(property(preserved, "result"), "plan");
        }

        AEKey product(Object candidate) throws Exception {
            return ((IPatternDetails) property(candidate, "details")).getPrimaryOutput().what();
        }

        Map<AEKey, Long> crafts(AelisCyclicDemandSolver.Plan<AEKey, Object> plan) throws Exception {
            var tasks = new HashMap<AEKey, Long>();
            for (var entry : plan.firings().entrySet()) tasks.put(product(entry.getKey()), entry.getValue().longValueExact());
            return tasks;
        }

        private Process pattern(TreeNode owner, int count, boolean pruned, IPatternDetails.IInput... inputs) throws Exception {
            var process = allocate(Process.class);
            process.pattern = AelisExactCyclicPlanningTest.pattern(owner.key, new GenericStack(owner.key, count), inputs);
            process.children = new LinkedHashMap<>();
            for (var input : inputs) {
                process.children.put(node((AEItemKey) input.getPossibleInputs()[0].what(), input), input.getMultiplier());
            }
            network.put(owner.key, List.of(process.pattern));
            if (pruned) owner.pruned = process;
            else owner.visible.add(process);
            return process;
        }

        private TreeNode node(AEItemKey key, IPatternDetails.IInput input) throws Exception {
            var node = allocate(TreeNode.class);
            node.key = key;
            node.input = input;
            node.visible = new ArrayList<>();
            node.level = level;
            return node;
        }

        private static <T> T allocate(Class<T> type) throws Exception {
            var field = Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            return type.cast(((Unsafe) field.get(null)).allocateInstance(type));
        }
    }

    private static final class TreeNode extends CraftingTreeNode implements AelisCraftingTreeNodeBridge {
        AEItemKey key;
        IPatternDetails.IInput input;
        Level level;
        ArrayList<CraftingTreeProcess> visible;
        Process pruned;
        private TreeNode() { super(null, null, null, 1, null, -1); }
        public CraftingCalculation molecularmanipulator$getJob() { throw new AssertionError(); }
        public CraftingTreeProcess molecularmanipulator$restoreProcess(ICraftingService service, IPatternDetails details) {
            assertSame(pruned.pattern, details);
            return pruned;
        }
        public AEKey molecularmanipulator$getWhat() { return key; }
        public long molecularmanipulator$getAmount() { return 1; }
        public IPatternDetails.IInput molecularmanipulator$getParentInput() { return input; }
        public Level molecularmanipulator$getLevel() { return level; }
        public boolean molecularmanipulator$canEmit() { return false; }
        public ArrayList<CraftingTreeProcess> molecularmanipulator$getProcesses() { return visible; }
        public void molecularmanipulator$buildChildPatterns() {}
        public Iterable<InputTemplate> molecularmanipulator$getValidItemTemplates(ICraftingInventory inventory) {
            return List.of(new InputTemplate(key, 1));
        }
        public void molecularmanipulator$request(CraftingSimulationState inventory, long count, KeyCounter containers) {
            throw new AssertionError();
        }
    }

    private static final class Process extends CraftingTreeProcess implements AelisCraftingTreeProcessBridge {
        IPatternDetails pattern;
        LinkedHashMap<CraftingTreeNode, Long> children;
        private Process() { super(null, null, null, null); }
        TreeNode child(int index) { return (TreeNode) List.copyOf(children.keySet()).get(index); }
        public IPatternDetails molecularmanipulator$getDetails() { return pattern; }
        public Map<CraftingTreeNode, Long> molecularmanipulator$getChildNodes() { return children; }
        public boolean molecularmanipulator$hasContainerItems() { return false; }
        public boolean molecularmanipulator$limitsQuantity() { return false; }
        public boolean molecularmanipulator$isPossible() { return true; }
        public void molecularmanipulator$setPossible(boolean value) { assertTrue(value); }
        public boolean molecularmanipulator$hasMultiplePaths() { return false; }
        public void molecularmanipulator$request(CraftingSimulationState inventory, long count) { throw new AssertionError(); }
    }

    @Test void exactCycleNbtRoundTripKeepsHugeStepCountsAndOutstandingOutputs() throws Exception {
        loadConfig(AelisCycleSeedPolicy.PRESERVE_MINIMUM);
        AEKey seed = AEItemKey.of(Items.EMERALD);
        AEKey definition = AEItemKey.of(Items.PAPER);
        var crafts = BigInteger.TEN.pow(25);
        var plan = new AelisCycleExecutionPlan(
                List.of(new AelisCycleExecutionPlan.Step(definition, crafts, Map.of(seed, 1L), Set.of(seed))),
                Map.of(seed, 1L), Set.of(seed), AelisCycleSeedPolicy.PRESERVE_MINIMUM,
                new AelisCycleExecutionPlan.Phase(Set.of(), Map.of(definition, Map.of(seed, 2L))));
        var runtime = AelisCycleRuntimeController.withCyclePhase(plan);
        runtime.patternDispatched(definition, Long.MAX_VALUE);
        var registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var encoded = AelisCycleExecutionNbt.write(runtime, registries);
        var restored = AelisCycleExecutionNbt.read(encoded, registries);
        assertNotNull(restored);
        assertEquals(plan, restored.plan());
        assertEquals(runtime.snapshot(), restored.snapshot());
        assertEquals(crafts.subtract(BigInteger.valueOf(Long.MAX_VALUE)), restored.exactRemainingCrafts());
        assertEquals(BigInteger.valueOf(Long.MAX_VALUE).multiply(BigInteger.TWO),
                restored.snapshot().exactPendingOutputs().get(seed));

        // Existing v2 saves remain readable through their native long fields.
        encoded.putInt("version", 2);
        encoded.remove("exactRemainingCrafts");
        encoded.remove("exactPendingOutputs");
        encoded.putLong("remainingCrafts", Long.MAX_VALUE - 1);
        encoded.getList("pendingOutputs", Tag.TAG_COMPOUND).getCompound(0).putLong("amount", 2);
        var step = encoded.getList("steps", Tag.TAG_COMPOUND).getCompound(0);
        step.remove("exactCrafts");
        var legacy = AelisCycleExecutionNbt.read(encoded, registries);
        assertNotNull(legacy);
        assertEquals(Long.MAX_VALUE - 1, legacy.remainingCrafts());
        assertEquals(Map.of(seed, 2L), legacy.snapshot().pendingOutputs());
    }

    private static IPatternDetails.IInput input(AEKey key, int amount) {
        return new IPatternDetails.IInput() {
            public GenericStack[] getPossibleInputs() { return new GenericStack[]{new GenericStack(key, 1)}; }
            public long getMultiplier() { return amount; }
            public boolean isValid(AEKey candidate, Level level) { return key.equals(candidate); }
            public AEKey getRemainingKey(AEKey candidate) { return null; }
        };
    }

    private static IPatternDetails pattern(AEKey seed) {
        return pattern(AEItemKey.of(Items.PAPER), new GenericStack(seed, 2));
    }

    private static IPatternDetails pattern(AEItemKey definition, GenericStack output, IPatternDetails.IInput... inputs) {
        return new IPatternDetails() {
            @Override public AEItemKey getDefinition() { return definition; }
            @Override public IInput[] getInputs() { return inputs; }
            @Override public List<GenericStack> getOutputs() { return List.of(output); }
        };
    }

    private static Object candidate(IPatternDetails pattern) throws Exception {
        var type = Class.forName(AelisPlanner.class.getName() + "$CompiledCandidate");
        var constructor = Arrays.stream(type.getDeclaredConstructors())
                .filter(c -> c.getParameterCount() == 12).findFirst().orElseThrow();
        constructor.setAccessible(true);
        return constructor.newInstance(0, null, pattern, List.of(), List.of(), pattern.getPrimaryOutput().amount(),
                false, false, false, null, null, List.of());
    }

    private static Object invoke(String name, Object... args) throws Exception {
        var method = Arrays.stream(AelisPlanner.class.getDeclaredMethods())
                .filter(m -> m.getName().equals(name) && m.getParameterCount() == args.length)
                .findFirst().orElseThrow();
        method.setAccessible(true);
        try { return method.invoke(null, args); }
        catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof Exception cause) throw cause;
            throw failure;
        }
    }

    private static Object property(Object instance, String name) throws Exception {
        var method = instance.getClass().getDeclaredMethod(name);
        method.setAccessible(true);
        return method.invoke(instance);
    }

    private static void loadConfig(AelisCycleSeedPolicy policy) throws Exception {
        var data = new SynchronizedConfig(TomlFormat.instance(), HashMap::new);
        Config.SPEC.correct(data);
        data.set("crafting.aelis.cycle_solver.seed_policy", policy.name());
        data.set("crafting.aelis.enable_big_integer_planning", true);
        var constructor = Class.forName("net.neoforged.fml.config.LoadedConfig")
                .getDeclaredConstructor(CommentedConfig.class, Path.class, ModConfig.class);
        constructor.setAccessible(true);
        Config.SPEC.acceptConfig((IConfigSpec.ILoadedConfig) constructor.newInstance(data, null, null));
    }
}
