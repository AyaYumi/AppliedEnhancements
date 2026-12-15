package com.appliedenhancements.api;

import static org.junit.jupiter.api.Assertions.*;

import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.crafting.ICraftingService;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.CraftingPlan;
import appeng.crafting.CraftingTreeNode;
import appeng.crafting.inv.CraftingSimulationState;
import appeng.crafting.inv.ListCraftingInventory;
import com.appliedenhancements.api.client.PatternQuickMoveSession;
import com.appliedenhancements.config.PlannerIntegration;
import com.appliedenhancements.runtime.AelisCraftingPlanRewrite;
import com.appliedenhancements.runtime.AelisCycleDispatchScope;
import com.appliedenhancements.runtime.AelisForcedPlan;
import com.appliedenhancements.test.TestAEKey;
import com.github.appliedenhancements.crafting.aelis.AelisLegacyCycleRecovery;
import com.github.appliedenhancements.crafting.aelis.AelisPlanner;
import com.github.appliedenhancements.integration.ae2.AelisCycleExecutionPlanCarrier;
import java.lang.reflect.Proxy;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

/** Exercises explicit entry points in the default, untransformed AE2 process. */
class DisabledIntegrationApiTest {
    private static final TestAEKey KEY = new TestAEKey("unchanged");
    private static final BigInteger HUGE = BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.ONE);

    @BeforeAll static void bootstrap() {
        net.neoforged.fml.loading.LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @SuppressWarnings("deprecation")
    @Test void noPlannerEntryPointTouchesTheNativeCalculationOrCallbacks() throws Exception {
        var tree = allocate(CraftingTreeNode.class);
        var inventory = new CraftingSimulationState() {
            @Override protected long simulateExtractParent(AEKey key, long amount) { return fail("inventory read"); }
            @Override protected Iterable<AEKey> findFuzzyParent(AEKey key) { return fail("inventory search"); }
        };
        var missing = new KeyCounter();
        missing.add(KEY, 17);
        var service = untouched(ICraftingService.class);
        var listener = untouched(AelisCraftingPlanner.ProgressListener.class);
        AelisCraftingPlanner.PauseCheckpoint pause = () -> fail("planner paused");
        for (var planner : List.of(AelisCraftingPlanner.create(1_000, 100, pause, listener),
                AelisCraftingPlanner.create(1_000, 100, pause, listener, service),
                AelisCraftingPlanner.createConfigured(pause, listener),
                AelisCraftingPlanner.createConfigured(pause, listener, service))) {
            var result = planner.tryExecute(tree, inventory, Long.MAX_VALUE, false, missing);
            assertTrue(result.shouldFallback());
            assertFalse(result.applied());
            assertNull(result.error());
            assertEquals("integration_disabled", result.fallbackReason());
            assertEquals(AelisFallbackReason.INTEGRATION_DISABLED, result.fallbackCategory());
        }
        for (var planner : List.of(MaxFastCraftingPlanner.create(1_000, 100, null, null),
                MaxFastCraftingPlanner.createConfigured(null, null))) {
            var legacy = planner.tryExecute(tree, inventory, 1, true, missing);
            assertTrue(legacy.shouldFallback());
            assertEquals(AelisFallbackReason.INTEGRATION_DISABLED, legacy.fallbackCategory());
        }
        var raw = new AelisPlanner.Session(1_000, 100, pause::pause, untouched(AelisPlanner.ProgressSink.class), service)
                .tryExecute(tree, inventory, 1, false, missing);
        assertFalse(raw.applied());
        assertNull(raw.branchFailure());
        assertNull(raw.error());
        assertEquals("integration_disabled", raw.fallbackReason());
        assertNull(AelisLegacyCycleRecovery.prove(null, missing, null, AelisCycleSeedPolicy.PRESERVE_MINIMUM));
        assertEquals(17, missing.get(KEY));
    }

    @Test void exactServiceRejectsSynchronouslyWithoutRequestingAHelperOrProjectingToLong() {
        for (var amount : List.of(BigInteger.ZERO, BigInteger.ONE, HUGE)) {
            assertThrows(IllegalStateException.class, () -> AelisExactCraftingService.begin(null,
                    () -> fail("queried requester"), KEY, amount));
            assertThrows(IllegalStateException.class, () -> AelisExactCraftingService.begin(null,
                    () -> fail("queried requester"), AelisCraftingRequest.of(KEY, amount)));
        }
    }

    @Test void startupApiEnablesRequestsBeforeConfigLoadAndCanTurnThemOffAgain() throws Exception {
        AelisPlannerControlApi.setEnabled(true);
        try {
            PlannerIntegration.applyConfig(false, false);
            assertTrue(AelisPlannerControlApi.isEnabled());
            assertThrows(NullPointerException.class, () -> AelisExactCraftingService.begin(null, null, KEY, HUGE));
            var planner = AelisCraftingPlanner.create(1000, 100, null, null);
            AelisPlannerControlApi.setEnabled(false);
            assertEquals("integration_disabled", planner.tryExecute(null, null, 1, false, null).fallbackReason());
            assertThrows(IllegalStateException.class, () -> AelisExactCraftingService.begin(null, null, KEY, HUGE));
            PlannerIntegration.applyConfig(true, true);
            assertTrue(AelisPlannerControlApi.isEnabled());
        } finally {
            PlannerIntegration.applyConfig(false, true);
        }
    }

    @Test void planOperationsPreserveIdentityEvenForForcedOrOutOfRangeQuantities() {
        var missing = new KeyCounter();
        missing.add(KEY, 4);
        var plan = new CraftingPlan(new GenericStack(KEY, 5), 0, true, false,
                new KeyCounter(), new KeyCounter(), missing, Map.of());
        assertSame(plan, AelisCycleExecutionApi.preparePlan(plan));
        assertSame(plan, AelisCycleExecutionApi.attachToPlan(null, plan));
        assertSame(plan, AelisCycleExecutionApi.copyMetadata(plan, plan));
        assertSame(plan, AelisExactCraftingPlanApi.attachExecutionMetadata(plan, HUGE, Map.of(), Map.of(KEY, HUGE)));
        assertSame(plan, AelisForcedPlan.prepare(plan));
        assertSame(plan, AelisCraftingPlanRewrite.rewriteOrdinaryPatterns(plan, ignored -> fail("rewrote plan")));
        assertEquals(BigInteger.valueOf(5), AelisExactCraftingPlanApi.getFinalOutputAmount(plan));
        assertTrue(plan.simulation());
        assertEquals(4, plan.missingItems().get(KEY));
    }

    @Test void attachedCycleDataCanBeReadWithoutInspectingTasksToInferAPhase() {
        var cycle = new AelisCycleExecutionPlan(List.of(new AelisCycleExecutionPlan.Step(KEY, 2, Map.of(), Set.of())),
                Map.of(), Set.of());
        var external = (CyclePlan) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{CyclePlan.class},
                (proxy, method, args) -> method.getName().equals("appliedenhancements$getCycleExecutionPlan")
                        ? cycle : fail("read " + method));
        assertSame(cycle, AelisCycleExecutionApi.getPlan(external).orElseThrow());
    }

    @Test void activeCycleStillEnforcesItsBatchLimitAfterDisabling() {
        var stock = new ListCraftingInventory(ignored -> fail("changed inventory"));
        var runtime = new AelisCycleRuntimeController(new AelisCycleExecutionPlan(List.of(
                new AelisCycleExecutionPlan.Step(KEY, 2, Map.of(KEY, 3L), Set.of())), Map.of(), Set.of(KEY)));
        AelisPlannerControlApi.setEnabled(true);
        try (var scope = AelisCycleDispatchScope.open(runtime)) {
            AelisPlannerControlApi.setEnabled(false);
            var batch = AelisBatchExecutionContext.acquire(KEY, stock);
            assertTrue(batch.hasCycleProtection());
            assertEquals(2, batch.maximumCrafts());
            assertThrows(IllegalStateException.class, () -> batch.beginDispatch(new KeyCounter[0], 3));
            var input = new KeyCounter();
            input.add(KEY, 3);
            try (var dispatch = batch.beginDispatch(new KeyCounter[]{input}, 1)) {
                dispatch.accepted();
            }
            assertEquals(1, runtime.remainingCrafts());
        } finally {
            PlannerIntegration.applyConfig(false, true);
        }
    }

    @Test void patternBatchMoveWorksWhileAelisIsDisabled() throws Exception {
        var player = allocate(ServerPlayer.class);
        var handled = new java.util.concurrent.atomic.AtomicInteger();
        PatternBatchMoveApi.registerMenuHandler(id("move"), 10, new PatternBatchMoveApi.MenuHandler() {
            @Override public boolean supports(AbstractContainerMenu menu) { return menu instanceof Menu; }
            @Override public PatternBatchMoveApi.Result movePatterns(
                    ServerPlayer p, AbstractContainerMenu m, PatternBatchMoveApi.Request req) {
                handled.incrementAndGet();
                return PatternBatchMoveApi.Result.success(req.sources().size());
            }
        });
        var request = new PatternBatchMoveApi.Request(23, List.of(new PatternSlotRef(1, 0)), List.of(2L), -1);
        player.containerMenu = new Menu();
        assertEquals(PatternBatchMoveApi.Result.success(1), PatternBatchMoveApi.execute(player, request));
        assertEquals(1, handled.get());
        player.containerMenu = new ExtensionMenu();
        assertEquals(PatternBatchMoveApi.Result.success(1), PatternBatchMoveApi.execute(player, request));
    }

    @Test void terminalPatternAndContextMenuApisWorkWhileAelisIsDisabled() throws Exception {
        var family = PatternTerminalIntegrationApi.Family.AE2_PATTERN_ACCESS;
        assertTrue(PatternTerminalIntegrationApi.supports(
                "appeng.client.gui.me.patternaccess.PatternAccessTermScreen", family));
        PatternTerminalIntegrationApi.register(id("terminal"), family, getClass().getName());
        assertTrue(PatternTerminalIntegrationApi.supports(this, family));

        var context = untouched(NetworkItemContextMenuApi.Context.class);
        var activated = new java.util.concurrent.atomic.AtomicBoolean();
        var menuEntry = new NetworkItemContextMenuApi.Entry(Component.literal("menu"), ignored -> activated.set(true));
        NetworkItemContextMenuApi.register(id("entries"), 10, c -> c == context ? List.of(menuEntry) : List.of());
        assertEquals(List.of(menuEntry), NetworkItemContextMenuApi.entries(context));
        menuEntry.activate(context);
        assertTrue(activated.get());

        var level = allocate(ServerLevel.class);
        var stack = Items.PAPER.getDefaultInstance();
        PatternDuplicateApi.registerOutputResolver(id("resolver"), 10, (s, l) -> s == stack ? List.of(KEY) : List.of());
        assertEquals(List.of(KEY), PatternDuplicateApi.resolveOutputs(stack, level));
        assertTrue(PatternDuplicateApi.outputMatchesSearch(stack, level, "unchanged"));
        assertFalse(PatternDuplicateApi.outputMatchesSearch(stack, level, "something_else"));
        var session = new PatternQuickMoveSession();
        session.setEnabled(true);
        assertTrue(session.enabled());
        assertTrue(session.beginSelection(1, 1, 0, 0, 10, 10, false));
        assertEquals(0, session.cutGroup(List.of()));
    }

    private static ResourceLocation id(String path) { return ResourceLocation.fromNamespaceAndPath("disabledtest", path); }

    interface CyclePlan extends ICraftingPlan, AelisCycleExecutionPlanCarrier {}

    private static <T> T untouched(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> fail("Disabled integration called " + method)));
    }

    // No game/world is running; disabled calls must not need any native state besides the open menu.
    private static <T> T allocate(Class<T> type) throws ReflectiveOperationException {
        var field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return type.cast(((Unsafe) field.get(null)).allocateInstance(type));
    }

    private static class Menu extends AbstractContainerMenu {
        Menu() { super(null, 23); }
        @Override public boolean stillValid(Player player) { return true; }
        @Override public ItemStack quickMoveStack(Player player, int slot) { return fail("moved native slot"); }
    }

    private static final class ExtensionMenu extends Menu implements PatternBatchMoveApi.MenuExtension {
        @Override public PatternBatchMoveApi.Result movePatterns(ServerPlayer player, PatternBatchMoveApi.Request request) {
            return PatternBatchMoveApi.Result.success(request.sources().size());
        }
    }
}
