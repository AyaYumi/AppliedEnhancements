package com.appliedenhancements.client.plan;

import appeng.api.client.AEKeyRendering;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AmountFormat;
import appeng.api.stacks.GenericStack;
import appeng.client.gui.StackWithBounds;
import appeng.client.gui.me.crafting.CraftConfirmScreen;
import appeng.client.gui.style.StyleManager;
import net.minecraft.client.gui.components.Button;
import appeng.menu.me.crafting.CraftingPlanSummary;
import com.appliedenhancements.AppliedEnhancements;
import com.appliedenhancements.Config;
import com.appliedenhancements.ae2.AelisPlanGraphMenuBridge;
import com.appliedenhancements.ae2.ForceCraftingMenuBridge;
import com.appliedenhancements.client.CraftingPathPresentation;
import com.appliedenhancements.client.CraftingPlanAmountFormatter;
import com.appliedenhancements.client.CraftingStorageFormatter;
import com.appliedenhancements.mixin.WidgetContainerAccessor;
import com.appliedenhancements.network.ServerConfigSyncState;
import com.appliedenhancements.plan.AelisCyclePreview;
import com.appliedenhancements.plan.AelisPlanGraph;
import com.github.appliedenhancements.integration.ae2.AelisCalculationPath;
import com.github.appliedenhancements.integration.ae2.AelisCalculationPathMenuBridge;
import com.github.appliedenhancements.integration.ae2.CraftingCalculationProgressMenuBridge;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;
import org.lwjgl.glfw.GLFW;

/** A client-only view over AE2's existing menu. Submission and error handling stay in AE2. */
public final class AelisCraftConfirmScreen extends CraftConfirmScreen {
    private static final int INK = 0xFF343343;
    private static final int MUTED = 0xFF767489;
    private static final int PINK = 0xFFE86FA7;
    private static final int CYCLIC_INK = 0xFF8B416B;
    private static final int GREEN = 0xFF3F754D;
    private static final int RED = 0xFFAD3E59;
    private static final int MISSING_BACKGROUND = 0xFFE7C4CB;
    private static final int MISSING_BACKGROUND_HOVER = 0xFFF1D4D9;
    private static final int GRAPH_TOP = 122;
    private static final int GRAPH_CONTROL_HEIGHT = 16;
    private static final int GRAPH_ZOOM_WIDTH = 74;
    private static final int GRAPH_LEFT = 14;
    private static final int GRAPH_INSPECTOR_GAP = 6;
    private static final String PREFIX = "gui.appliedenhancements.plan.";
    private static final ResourceLocation MARK = AppliedEnhancements.id("textures/gui/aelis_mark.png");
    private final CraftConfirmScreen original;
    private AelisPlanLayout layout;
    private AelisPlanRows.Filter filter = AelisPlanRows.Filter.ALL;
    private String query = "";
    private List<AelisPlanRows.Row<AEKey>> rows = List.of();
    private List<AelisPlanRows.Row<AEKey>> visible = List.of();
    private Object[] sources = new Object[0];
    private final Map<AelisPlanRows.Filter, PlanFilterButton> filterButtons = new LinkedHashMap<>();
    private EditBox search;
    private int compactSearchX, compactSearchY, compactSearchWidth;
    private boolean compactSearchVisible;
    private PlanButton start;
    private PlanButton cpu;
    private PlanButton bookmark;
    private int scroll;
    private boolean draggingScroll;
    private boolean cyclicColumn;
    private View view = View.LIST;
    private TreeMode treeMode = TreeMode.GRAPH;
    private AelisGraphLayout.Orientation graphOrientation = AelisGraphLayout.Orientation.VERTICAL;
    private boolean hideStoredBranches;
    private boolean compactInspectorOpen;
    private boolean fullscreenInspectorOpen = true;
    private boolean autoFocusedGraph;
    private AEKey pendingLocateKey;
    private AelisPlanGraph graph;
    private AelisGraphLayout.Drawing graphDrawing;
    private AelisGraphScene graphScene;
    private final AelisGraphStyle graphStyle = new AelisGraphStyle();
    private CompletableFuture<GraphView> pendingGraphView;
    private int locateWhenReady = -1;
    private boolean movedGraphNode;
    private boolean graphLayoutFailed;
    private final Map<Integer, AelisGraphStyle.Card> graphCards = new HashMap<>();
    private Map<Integer, AelisPlanRows.Row<AEKey>> graphRows = Map.of();
    private List<Integer> graphSearchResults = List.of();
    private Set<Integer> graphMatches = Set.of();
    private List<Integer> graphMissingNodes = List.of();
    private int graphMissingCursor = -1;
    private int graphMatchIndex;
    private boolean hasMissing;
    private int selectedGraphNode = -1;
    private int graphDetailScroll;
    private List<AelisPlanGraph.Edge> graphConsumers = List.of();
    private List<AelisPlanGraph.Edge> graphDetails = List.of();
    private List<FormattedCharSequence> graphHintLines = List.of();
    private AelisPlanLayout.GraphArea graphArea;
    private final AelisGraphViewport graphViewport = new AelisGraphViewport();
    private final Set<Integer> collapsedGraphGroups = new HashSet<>();
    private final Set<Integer> foldedGraphNodes = new HashSet<>();
    private final AelisGraphInteraction graphInteraction = new AelisGraphInteraction(AelisGraphLayout.CYCLE_SIDE_INSET);
    private boolean draggingGraph;
    private boolean draggingMinimap;
    private double graphLastX;
    private double graphLastY;
    private int lastClickedGraphNode = -1;
    private long lastClickedGraphTime;
    private final Set<Integer> outlineExpanded = new HashSet<>();
    private List<AelisGraphOutline.Entry> outlineEntries = List.of();
    private int outlineScroll;
    private int lastClickedOutlineRow = -1;
    private long lastClickedOutlineTime;
    private final AelisGraphFocus.State focusState = new AelisGraphFocus.State();
    private AelisCyclePreview cyclePreview;
    private AelisGraphCycleRoles graphCycleRoles = AelisGraphCycleRoles.EMPTY;
    private final List<ToolbarChip> toolbarChips = new ArrayList<>();
    private PlanButton viewToggle;
    private PlanButton fullscreenToggle;
    private boolean graphFullscreen;
    private final Map<AbstractWidget, Boolean> planControlVisibility = new LinkedHashMap<>();

    private enum View { LIST, TREE }
    private enum TreeMode { GRAPH, OUTLINE, FOCUS }
    private record GraphView(AelisGraphLayout.Drawing drawing, AelisGraphScene scene) {}
    private record ToolbarChip(int x, int y, int width, int height, Component label, Component tooltip,
            boolean active, int tone, Runnable action) {
        static final int TONE_DEFAULT = 0, TONE_AMBER = 1;
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + width && my >= y && my < y + height;
        }
    }

    public AelisCraftConfirmScreen(CraftConfirmScreen original, Inventory inventory) {
        super(original.getMenu(), inventory, tr("title"),
                StyleManager.loadStyleDoc("/screens/appliedenhancements/aelis_craft_confirm.json"));
        this.original = original;
        var access = (WidgetContainerAccessor) widgets;
        access.appliedenhancements$getWidgets().clear();
        access.appliedenhancements$getCompositeWidgets().clear();
        style.getText().keySet().forEach(id -> setTextHidden(id, true));
    }

    public boolean isGraphFullscreen() { return graphFullscreen; }

    @Override
    protected void init() {
        stopGraphDrag();
        draggingScroll = false;
        layout = AelisPlanLayout.fit(width, height);
        updateGraphHint();
        imageWidth = layout.width();
        imageHeight = layout.height();
        super.init();
        if (!layout.usable()) {
            AelisPlanScreenEvents.showOriginal(this, original);
            return;
        }
        filterButtons.clear();
        int x = 14;
        for (var value : AelisPlanRows.Filter.values()) {
            int buttonWidth = value == AelisPlanRows.Filter.ALL ? 37 : 47;
            var button = addRenderableWidget(new PlanFilterButton(leftPos + x, topPos + 77, buttonWidth, 17,
                    tr("filter." + value.name().toLowerCase(Locale.ROOT)),
                    () -> { filter = value; refreshFilter(); }));
            filterButtons.put(value, button);
            x += buttonWidth + 3;
        }
        int viewButtonX = layout.tableRight() - 66;
        search = new EditBox(font, leftPos + x + 3, topPos + 78,
                Math.max(12, viewButtonX - x - 7), 15, tr("search"));
        compactSearchX = search.getX();
        compactSearchY = search.getY();
        compactSearchWidth = search.getWidth();
        compactSearchVisible = search.visible = viewButtonX - x >= 62;
        search.setMaxLength(100);
        search.setHint(tr("search"));
        search.setTextColor(0xFFEDEBF4);
        search.setValue(query);
        search.setResponder(value -> { query = value; refreshFilter(); });
        addRenderableWidget(search);
        viewToggle = button(viewButtonX, 77, 62, 17, tr("view.tree"), () ->
                setView(view == View.LIST ? View.TREE : View.LIST));
        updateViewToggle();

        cpu = button(14, layout.cpuButtonTop(), imageWidth - 28, AelisPlanLayout.FOOTER_BUTTON_HEIGHT, tr("cpu.auto"),
                () -> menu.cycleSelectedCPU(!isHandlingRightClick()));
        cpu.setTooltip(Tooltip.create(tr("cpu.tip")));
        int actions = layout.actionButtonTop();
        button(14, actions, 52, AelisPlanLayout.FOOTER_BUTTON_HEIGHT, tr("cancel"), menu::goBack);
        button(70, actions, 73, AelisPlanLayout.FOOTER_BUTTON_HEIGHT, tr("original"),
                () -> AelisPlanScreenEvents.showOriginal(this, original));
        bookmark = button(147, actions, imageWidth - 261, AelisPlanLayout.FOOTER_BUTTON_HEIGHT,
                tr("bookmark"), this::bookmarkMissing);
        start = button(imageWidth - 110, actions, 96, AelisPlanLayout.FOOTER_BUTTON_HEIGHT, tr("start"), this::startSafely);
        start.active = cpu.active = bookmark.active = viewToggle.active = false;
        refreshFilter();
        planControlVisibility.clear();
        fullscreenToggle = addRenderableWidget(new GraphFullscreenButton());
        updateGraphLayout();
        positionGraph(graphFullscreen);
    }

    private void setGraphFullscreen(boolean fullscreen) {
        stopGraphDrag();
        draggingScroll = false;
        setFocused(null);
        setDragging(false);
        search.setFocused(false);
        graphFullscreen = fullscreen;
        updateGraphLayout();
        positionGraph(fullscreen);
    }

    private boolean fullscreenTwoRowToolbar() {
        return graphFullscreen && imageHeight >= 250;
    }

    private void updateGraphLayout() {
        layout = graphFullscreen ? AelisPlanLayout.fullscreen(width, height) : AelisPlanLayout.fit(width, height);
        imageWidth = layout.width();
        imageHeight = layout.height();
        leftPos = (width - imageWidth) / 2;
        topPos = (height - imageHeight) / 2;
        updateGraphHint();
        updateControlVisibility();
        Component label = tr(graphFullscreen ? "tree.exit_fullscreen" : "tree.fullscreen");
        fullscreenToggle.setMessage(label);
        fullscreenToggle.setTooltip(Tooltip.create(tr(graphFullscreen ? "tree.exit_fullscreen_tip" : "tree.fullscreen_tip")));
        fullscreenToggle.setWidth(Math.max(38, font.width(label) + 10));
        fullscreenToggle.setPosition(leftPos + graphRight() - 4 - fullscreenToggle.getWidth(),
                topPos + graphControlsTop());
        fullscreenToggle.visible = view == View.TREE;
        if (graphFullscreen) {
            int searchRight = (treeMode == TreeMode.GRAPH ? graphZoomRight() - GRAPH_ZOOM_WIDTH : graphZoomRight()) - 6;
            int minLeft = graphModeRightEstimate() + 8;
            int available = searchRight - minLeft;
            search.visible = available >= 54;
            if (search.visible) {
                int sw = Math.min(156, available);
                search.setPosition(leftPos + searchRight - sw, topPos + graphControlsTop());
                search.setWidth(sw);
            }
        } else {
            search.visible = compactSearchVisible;
            search.setPosition(compactSearchX, compactSearchY);
            search.setWidth(compactSearchWidth);
        }
        rebuildToolbarChips();
    }

    private int graphModeRightEstimate() {
        int x = graphFullscreen && imageWidth >= 460 ? 24 + font.width(tr("view.tree")) : 18;
        for (var mode : TreeMode.values()) {
            x += Math.max(26, font.width(modeLabel(mode)) + 8) + 2;
        }
        return x;
    }

    private void acceptCyclePreview(AelisCyclePreview next) {
        if (next == cyclePreview) return;
        cyclePreview = next;
        rebuildCycleRoles();
        if (graph != null) {
            graphCards.clear();
            graphStyle.invalidate();
            rebuildGraphView(true);
        }
    }

    private void rebuildCycleRoles() {
        graphCycleRoles = graph == null ? AelisGraphCycleRoles.EMPTY
                : AelisGraphCycleRoles.analyze(graph, cyclePreview);
    }

    private void updateControlVisibility() {
        if (graphFullscreen) {
            for (var child : children()) {
                if (child instanceof AbstractWidget widget && widget != fullscreenToggle && widget != search) {
                    planControlVisibility.putIfAbsent(widget, widget.visible);
                    widget.visible = false;
                }
            }
        } else {
            planControlVisibility.forEach((widget, visible) -> widget.visible = visible);
            planControlVisibility.clear();
        }
    }

    private int graphCanvasTop() {
        if (!graphFullscreen) return GRAPH_TOP;
        return fullscreenTwoRowToolbar() ? 48 : 30;
    }

    private int graphToolbarTop() { return graphFullscreen ? 6 : 98; }

    private int graphControlsTop() {
        return graphFullscreen ? 9 : graphToolbarTop() + (GRAPH_TOP - graphToolbarTop() - GRAPH_CONTROL_HEIGHT) / 2;
    }

    private int graphSecondRowTop() { return 28; }

    private int graphControlsTextY() { return graphControlsTop() + (GRAPH_CONTROL_HEIGHT - font.lineHeight + 1) / 2; }

    private int graphPanelBottom() { return graphFullscreen ? imageHeight - 6 : layout.footerTop() - 4; }

    private int graphZoomRight() { return fullscreenToggle.getX() - leftPos - 4; }

    private void setView(View next) {
        stopGraphDrag();
        draggingScroll = false;
        view = next;
        updateViewToggle();
        if (view == View.TREE && menu instanceof AelisPlanGraphMenuBridge bridge) {
            acceptGraph(bridge.appliedenhancements$getPlanGraph());
            acceptCyclePreview(bridge.appliedenhancements$getCyclePreview());
            if (graph == null) bridge.appliedenhancements$requestPlanGraph();
        }
        rebuildToolbarChips();
    }

    private void setTreeMode(TreeMode next, boolean manual) {
        if (treeMode == next && !manual) return;
        stopGraphDrag();
        if (manual) autoFocusedGraph = false;
        treeMode = next;
        if (treeMode == TreeMode.OUTLINE) {
            rebuildOutline();
            scrollToOutlineNode(selectedGraphNode);
        } else if (treeMode == TreeMode.FOCUS && selectedGraphNode >= 0) {
            focusState.visit(selectedGraphNode);
        } else if (treeMode == TreeMode.GRAPH && graphScene != null) {
            if (selectedGraphNode >= 0 && graphScene.box(selectedGraphNode) != null) {
                focusGraphNode(selectedGraphNode);
            } else {
                positionGraph(graphFullscreen);
            }
        }
        updateGraphLayout();
    }

    private void updateViewToggle() {
        if (fullscreenToggle != null) fullscreenToggle.visible = view == View.TREE;
        if (viewToggle == null) return;
        search.setTooltip(view == View.TREE ? Tooltip.create(tr("tree.search_tip")) : null);
        viewToggle.setMessage(tr(view == View.LIST ? "view.tree" : "view.list"));
        viewToggle.setTooltip(Tooltip.create(tr(view == View.LIST ? "view.tree_tip" : "view.list_tip")));
    }

    private void acceptGraph(AelisPlanGraph next) {
        if (next == graph) return;
        stopGraphDrag();
        graphInteraction.clear();
        collapsedGraphGroups.clear();
        foldedGraphNodes.clear();
        graphViewport.reset();
        graphDrawing = null;
        graphScene = null;
        pendingGraphView = null;
        locateWhenReady = -1;
        graph = next;
        graphLayoutFailed = false;
        autoFocusedGraph = false;
        selectedGraphNode = graph == null ? -1 : graph.root();
        graphConsumers = List.of();
        graphDetails = List.of();
        graphDetailScroll = 0;
        outlineScroll = 0;
        outlineExpanded.clear();
        outlineEntries = List.of();
        focusState.reset(selectedGraphNode);
        rebuildCycleRoles();
        rebuildGraphMaterials();
        if (graph != null) {
            outlineExpanded.addAll(AelisGraphOutline.defaultExpanded(graph, graphRows));
            int threshold = Config.TREE_FOCUS_AUTO_THRESHOLD.get();
            if (threshold > 0 && graph.keys().size() >= threshold) {
                treeMode = TreeMode.FOCUS;
                autoFocusedGraph = true;
            } else {
                treeMode = TreeMode.GRAPH;
            }
        }
        updateGraphHint();
        updateGraphMatches();
        rebuildOutline();
        if (graph != null) {
            rebuildGraphView(true);
            if (pendingLocateKey != null) {
                var targetKey = pendingLocateKey;
                pendingLocateKey = null;
                int node = findNodeByKey(targetKey);
                if (node >= 0) locateNodeAcrossModes(node);
            }
        }
        updateGraphLayout();
    }

    private int findNodeByKey(AEKey key) {
        if (graph == null || key == null) return -1;
        for (int i = 0; i < graph.keys().size(); i++) {
            if (graph.keys().get(i).equals(key)) return i;
        }
        return -1;
    }

    private void stopGraphDrag() {
        draggingGraph = false;
        draggingMinimap = false;
        graphInteraction.release();
        if (movedGraphNode) {
            movedGraphNode = false;
            if (graphDrawing != null && largeGraph()) rebuildGraphView(false);
        }
    }

    private PlanButton button(int x, int y, int w, int h, Component label, Runnable action) {
        return addRenderableWidget(new PlanButton(leftPos + x, topPos + y, w, h, label, action));
    }

    @Override
    protected void updateBeforeRender() {
        if (!Config.ENABLE_AELIS_PLAN_SCREEN.get()) {
            switchToScreen(original);
            return;
        }
        super.updateBeforeRender();
        if (minecraft.screen != this || start == null) return;
        if (graphFullscreen) updateControlVisibility();
        var plan = menu.getPlan();
        var bridge = (AelisCalculationPathMenuBridge) menu;
        if (plan != null && !bridge.molecularmanipulator$getCalculationPath().isAelisAttempt()) {
            switchToScreen(original);
            return;
        }
        if (plan == null) {
            draggingScroll = false;
            if (sources.length != 0) {
                sources = new Object[0];
                rows = List.of();
                cyclicColumn = false;
                hasMissing = false;
                refreshFilter();
            }
            acceptGraph(null);
            acceptCyclePreview(null);
            start.active = cpu.active = bookmark.active = viewToggle.active = false;
            start.setMessage(tr("start"));
            start.setTooltip(Tooltip.create(status()));
            cpu.setMessage(status());
            bookmark.setTooltip(Tooltip.create(status()));
            return;
        }
        viewToggle.active = true;
        var craft = bridge.appliedenhancements$getBigIntegerCraftAmounts();
        var stored = bridge.appliedenhancements$getBigIntegerStoredAmounts();
        var missing = bridge.appliedenhancements$getBigIntegerMissingAmounts();
        var cyclic = bridge.appliedenhancements$getBigIntegerCyclicCraftAmounts();
        Object[] nextSources = {plan, craft, stored, missing, cyclic};
        boolean changed = sources.length != nextSources.length;
        for (int i = 0; !changed && i < sources.length; i++) changed = sources[i] != nextSources[i];
        if (changed) {
            sources = nextSources;
            rebuildRows(plan, craft, stored, missing, cyclic);
        }
        if (view == View.TREE && menu instanceof AelisPlanGraphMenuBridge graphBridge) {
            var nextGraph = graphBridge.appliedenhancements$getPlanGraph();
            if (nextGraph == null && (graph != null || changed)) {
                acceptGraph(null);
                acceptCyclePreview(null);
                graphBridge.appliedenhancements$requestPlanGraph();
            } else if (nextGraph != null && nextGraph != graph) {
                acceptGraph(nextGraph);
            }
            var nextCycle = graphBridge.appliedenhancements$getCyclePreview();
            if (nextCycle != cyclePreview) {
                acceptCyclePreview(nextCycle);
            }
        }
        finishGraphView();
        boolean forcing = forceStartRequested();
        start.active = canStart() || forcing;
        start.setMessage(tr(forcing ? "force_start" : "start"));
        start.setTooltip(Tooltip.create(forcing ? tr("force_tip") : canStart() ? tr("start_tip")
                : bridge.molecularmanipulator$getCalculationPath() == AelisCalculationPath.AELIS
                        ? Component.empty().append(status()).append("\n").append(tr("force_hint")) : status()));
        bookmark.active = OptionalPlanBookmarks.available() && hasMissing;
        bookmark.setTooltip(Tooltip.create(tr(!OptionalPlanBookmarks.available() ? "bookmark_unavailable"
                : bookmark.active ? "bookmark_tip" : "bookmark_none")));
        cpu.active = !plan.isSimulation() || forcing;
        Component selected = menu.hasNoCPU() ? tr("cpu.none")
                : menu.cpuName == null ? tr("cpu.auto") : menu.cpuName;
        Component details = menu.cpuName == null || menu.hasNoCPU() ? Component.empty()
                : tr("cpu.capacity", CraftingStorageFormatter.formatBytes(menu.getCpuAvailableBytes()),
                        menu.getCpuCoProcessors());
        cpu.setMessage(tr("cpu.selected", selected, details));
    }

    private void rebuildRows(CraftingPlanSummary plan, Map<AEKey, BigInteger> craft,
            Map<AEKey, BigInteger> stored, Map<AEKey, BigInteger> missing, Map<AEKey, BigInteger> cyclic) {
        var entries = new LinkedHashMap<AEKey, long[]>();
        for (var entry : plan.getEntries()) {
            entries.put(entry.getWhat(), new long[] {
                    entry.getStoredAmount(), entry.getCraftAmount(), entry.getMissingAmount()});
        }
        for (var amounts : List.of(craft, stored, missing, cyclic)) {
            amounts.keySet().forEach(key -> entries.putIfAbsent(key, new long[3]));
        }
        var result = new ArrayList<AelisPlanRows.Row<AEKey>>(entries.size());
        for (var entry : entries.entrySet()) {
            var key = entry.getKey();
            var amount = entry.getValue();
            result.add(new AelisPlanRows.Row<>(key, AEKeyRendering.getDisplayName(key).getString(),
                    key.toString(), AelisPlanRows.exact(stored, key, amount[0]),
                    AelisPlanRows.exact(craft, key, amount[1]), AelisPlanRows.exact(missing, key, amount[2]),
                    AelisPlanRows.exact(cyclic, key, 0)));
        }
        rows = List.copyOf(result);
        cyclicColumn = AelisPlanRows.hasCyclicAmounts(rows);
        hasMissing = rows.stream().anyMatch(row -> row.missing().signum() > 0);
        if (graph != null) rebuildGraphMaterials();
        refreshFilter();
    }

    private boolean largeGraph() { return graph != null && graph.keys().size() >= AelisGraphLayout.LARGE_GRAPH; }

    private void rebuildGraphMaterials() {
        graphCards.clear();
        graphStyle.invalidate();
        graphMissingCursor = -1;
        if (graph == null) {
            graphRows = Map.of();
            graphMissingNodes = List.of();
            return;
        }
        var byKey = new HashMap<AEKey, AelisPlanRows.Row<AEKey>>();
        for (var row : rows) byKey.put(row.key(), row);
        var materials = new HashMap<Integer, AelisPlanRows.Row<AEKey>>();
        var missingList = new ArrayList<Integer>();
        for (int i = 0; i < graph.keys().size(); i++) {
            var key = graph.keys().get(i);
            var row = byKey.get(key);
            if (row == null) row = new AelisPlanRows.Row<>(key, AEKeyRendering.getDisplayName(key).getString(),
                    key.toString(), BigInteger.ZERO, BigInteger.ZERO, BigInteger.ZERO, BigInteger.ZERO);
            materials.put(i, row);
            if (row.missing().signum() > 0) missingList.add(i);
        }
        graphRows = Map.copyOf(materials);
        graphMissingNodes = List.copyOf(missingList);
    }

    private Set<Integer> satisfiedNodes() {
        if (!hideStoredBranches || graph == null) return Set.of();
        var set = new HashSet<Integer>();
        for (var entry : graphRows.entrySet()) {
            var r = entry.getValue();
            if (r.missing().signum() == 0 && r.craft().signum() == 0 && r.cyclic().signum() == 0
                    && r.stored().signum() > 0) {
                set.add(entry.getKey());
            }
        }
        return set;
    }

    private AelisGraphStyle.Card graphCard(int node) {
        return graphCards.computeIfAbsent(node, i -> AelisGraphStyle.card(font, graphRows.get(i),
                i == graph.root(), largeGraph(), graphCycleRoles.role(i)));
    }

    private void updateGraphMatches() {
        graphMatchIndex = -1;
        String needle = query.strip().toLowerCase(Locale.ROOT);
        if (graph == null || needle.isEmpty() && filter == AelisPlanRows.Filter.ALL) {
            graphSearchResults = List.of();
            graphMatches = Set.of();
            return;
        }
        var matching = new ArrayList<Integer>();
        for (int i = 0; i < graph.keys().size(); i++) {
            var row = graphRows.get(i);
            if (filter.accepts(row) && (needle.isEmpty() || row.name().toLowerCase(Locale.ROOT).contains(needle)
                    || row.searchId().toLowerCase(Locale.ROOT).contains(needle))) matching.add(i);
        }
        graphSearchResults = List.copyOf(matching);
        graphMatches = Set.copyOf(matching);
    }

    private void rebuildOutline() {
        if (graph == null) {
            outlineEntries = List.of();
            return;
        }
        var matches = query.isBlank() && filter == AelisPlanRows.Filter.ALL ? null : graphMatches;
        outlineEntries = AelisGraphOutline.buildEntries(graph, outlineExpanded, matches, satisfiedNodes(), graphRows);
    }

    private void rebuildGraphView(boolean layoutChanged) {
        var source = graph;
        if (source == null) return;
        var positions = graphInteraction.snapshot();
        var previous = layoutChanged ? null : graphDrawing;
        var foldedCycles = Set.copyOf(collapsedGraphGroups);
        var foldedNodes = Set.copyOf(foldedGraphNodes);
        var satisfied = satisfiedNodes();
        var orientation = graphOrientation;
        var roles = graphCycleRoles;
        if (largeGraph()) {
            pendingGraphView = CompletableFuture.supplyAsync(() -> {
                var drawing = previous == null
                        ? AelisGraphLayout.buildTree(source, null, foldedCycles, foldedNodes, satisfied,
                                Map.of(), orientation, roles)
                        : previous;
                return new GraphView(drawing, new AelisGraphScene(source, drawing, positions, roles));
            }, Util.backgroundExecutor());
        } else {
            var sizes = new HashMap<Integer, AelisGraphLayout.NodeSize>();
            if (previous == null) for (int i = 0; i < source.keys().size(); i++) sizes.put(i, graphCard(i).size());
            var matches = query.isBlank() && filter == AelisPlanRows.Filter.ALL ? null : graphMatches;
            var drawing = previous == null
                    ? AelisGraphLayout.buildTree(source, matches, foldedCycles, foldedNodes, satisfied,
                            sizes, orientation, roles)
                    : previous;
            applyGraphView(new GraphView(drawing, new AelisGraphScene(source, drawing, positions, roles)));
        }
    }

    private void finishGraphView() {
        if (pendingGraphView == null || !pendingGraphView.isDone()) return;
        var finished = pendingGraphView;
        pendingGraphView = null;
        try {
            applyGraphView(finished.join());
        } catch (CompletionException failure) {
            graphLayoutFailed = true;
            locateWhenReady = -1;
            com.appliedenhancements.runtime.AelisPlanningLog.warning("graph_layout",
                    "Unable to lay out the crafting dependency graph", failure.getCause());
        }
    }

    private void applyGraphView(GraphView next) {
        boolean initial = graphScene == null;
        graphDrawing = next.drawing();
        graphScene = next.scene();
        refreshSelectedLinks();
        if (initial) positionGraph(graphFullscreen);
        else graphViewport.allowFit(Math.min(graphViewport.zoom(), graphFitScale(graphScene.bounds())));
        if (locateWhenReady >= 0) {
            int node = locateWhenReady;
            locateWhenReady = -1;
            focusGraphNode(node);
        }
    }

    private void selectGraphNode(int node) {
        selectedGraphNode = node;
        graphDetailScroll = 0;
        refreshSelectedLinks();
        if (treeMode == TreeMode.FOCUS && node >= 0) {
            focusState.visit(node);
        }
    }

    private void refreshSelectedLinks() {
        if (graphScene == null || selectedGraphNode < 0) {
            graphConsumers = List.of();
            graphDetails = List.of();
            return;
        }
        graphConsumers = sortedEdges(graphScene.consumerEdges(selectedGraphNode), true);
        graphDetails = sortedEdges(graphScene.providerEdges(selectedGraphNode), false);
    }

    private List<AelisPlanGraph.Edge> sortedEdges(List<AelisPlanGraph.Edge> edges, boolean upstream) {
        if (edges.size() <= 1) return edges;
        var copy = new ArrayList<>(edges);
        copy.sort(Comparator.<AelisPlanGraph.Edge>comparingInt(e -> {
            var r = graphRows.get(upstream ? e.consumer() : e.input());
            if (r == null) return 4;
            if (r.missing().signum() > 0) return 0;
            if (r.cyclic().signum() > 0) return 1;
            if (r.craft().signum() > 0) return 2;
            if (r.stored().signum() > 0) return 3;
            return 4;
        }).thenComparing(AelisPlanGraph.Edge::alternative)
          .thenComparingInt(e -> upstream ? e.consumer() : e.input()));
        return List.copyOf(copy);
    }

    private void updateGraphHint() {
        Component hint;
        if (graph != null && !graph.complete()) {
            hint = tr("tree.truncated");
        } else if (autoFocusedGraph && treeMode == TreeMode.FOCUS && graph != null) {
            hint = tr("tree.auto_focus_notice", graph.keys().size());
        } else if (graphFullscreen) {
            hint = graphLegend();
        } else {
            hint = tr("tree.hint");
        }
        graphHintLines = font.split(hint, Math.max(1, layout.tableRight() - 26));
        graphArea = layout.graphArea(graphCanvasTop(), graphHintLines.size(), font.lineHeight, graphFullscreen);
    }

    private static Component graphLegend() {
        return Component.empty()
                .append(tr("tree.node_target").withStyle(style -> style.withColor(AelisGraphStyle.VIOLET & 0xFFFFFF))).append("  ·  ")
                .append(tr("tree.node_craft").withStyle(style -> style.withColor(AelisGraphStyle.BLUE & 0xFFFFFF))).append("  ·  ")
                .append(tr("tree.node_stored").withStyle(style -> style.withColor(AelisGraphStyle.GREEN & 0xFFFFFF))).append("  ·  ")
                .append(tr("tree.node_missing").withStyle(style -> style.withColor(AelisGraphStyle.AMBER & 0xFFFFFF))).append("  ·  ")
                .append(tr("tree.cycle.main_badge").withStyle(style -> style.withColor(AelisGraphStyle.PINK & 0xFFFFFF))).append("  ·  ")
                .append(tr("tree.cycle.catalyst_badge").withStyle(style -> style.withColor(AelisGraphStyle.CATALYST & 0xFFFFFF))).append("  ·  ")
                .append(tr("tree.alternative"));
    }

    private int graphHintTop() { return graphArea.hintTop(); }

    private int graphCanvasBottom() { return graphArea.bottom(); }

    private int graphRight() { return layout.tableRight() - 2; }

    private boolean inspectorCanFit() {
        return graphRight() - GRAPH_LEFT >= (graphFullscreen ? 280 : 284)
                && graphCanvasBottom() - graphCanvasTop() >= 92;
    }

    private boolean isInspectorWanted() {
        return graphFullscreen ? fullscreenInspectorOpen : compactInspectorOpen;
    }

    private boolean hasGraphInspector() {
        return treeMode == TreeMode.GRAPH && isInspectorWanted()
                && graphDrawing != null && !graphDrawing.groups().isEmpty()
                && graphRows.containsKey(selectedGraphNode) && inspectorCanFit();
    }

    private int graphCanvasRight() {
        int inspector = graphFullscreen ? net.minecraft.util.Mth.clamp((graphRight() - GRAPH_LEFT) * 28 / 100, 148, 220) : 128;
        return graphRight() - (hasGraphInspector() ? inspector + GRAPH_INSPECTOR_GAP : 0);
    }

    private double graphCenterX() { return (GRAPH_LEFT + graphCanvasRight()) / 2.0; }

    private double graphCenterY() { return (graphCanvasBottom() - graphCanvasTop()) / 2.0; }

    private double graphFitScale(AelisGraphInteraction.Bounds bounds) {
        return Math.min((graphCanvasRight() - GRAPH_LEFT - 12.0) / Math.max(1, bounds.width()),
                (graphCanvasBottom() - graphCanvasTop() - 12.0) / Math.max(1, bounds.height()));
    }

    private void positionGraph(boolean fit) {
        var bounds = graphScene == null ? null : graphScene.bounds();
        if (bounds == null || bounds.width() <= 0 || bounds.height() <= 0) return;
        double canvasWidth = graphCanvasRight() - GRAPH_LEFT;
        double canvasHeight = graphCanvasBottom() - graphCanvasTop();
        double scale = graphFitScale(bounds);
        graphViewport.allowFit(scale);
        if (fit) {
            graphViewport.place(Math.min(scale, 1), graphCenterX(), graphCenterY(),
                    bounds.x() + bounds.width() / 2, bounds.y() + bounds.height() / 2);
        } else {
            var root = graphScene.box(graph.root());
            var target = graphScene.cycleBounds(graph.root());
            if (target == null && root != null) {
                target = new AelisGraphInteraction.Bounds(root.x(), root.y(), root.width(), root.height());
            }
            if (target == null) target = bounds;
            double zoom = Math.min(.85, Math.min((canvasWidth - 12) / target.width(),
                    (canvasHeight - 10) / target.height()));
            double clamped = Math.max(Math.min(.85, scale), zoom);
            if (graphOrientation == AelisGraphLayout.Orientation.HORIZONTAL) {
                graphViewport.place(clamped, GRAPH_LEFT + 10, graphCenterY(),
                        target.x(), target.y() + target.height() / 2);
            } else {
                graphViewport.place(clamped, graphCenterX(), 6,
                        target.x() + target.width() / 2, target.y());
            }
        }
    }

    private static Component modeLabel(TreeMode mode) {
        return tr("tree.mode." + mode.name().toLowerCase(Locale.ROOT));
    }

    private static Component modeTooltip(TreeMode mode) {
        return tr("tree.mode." + mode.name().toLowerCase(Locale.ROOT) + "_tip");
    }

    private void rebuildToolbarChips() {
        toolbarChips.clear();
        if (view != View.TREE || fullscreenToggle == null) return;
        int row1Y = graphControlsTop();
        int row1MaxX = (treeMode == TreeMode.GRAPH ? graphZoomRight() - GRAPH_ZOOM_WIDTH : graphZoomRight()) - 4;
        if (graphFullscreen && search != null && search.visible) {
            row1MaxX = Math.min(row1MaxX, search.getX() - leftPos - 6);
        }
        int x = graphFullscreen && imageWidth >= 460 ? 24 + font.width(tr("view.tree")) : 16;

        // 1. Mode pills: Graph | Outline | Focus.
        for (var mode : TreeMode.values()) {
            var lbl = modeLabel(mode);
            int w = Math.max(26, font.width(lbl) + 8);
            if (x + w > row1MaxX) break;
            var m = mode;
            toolbarChips.add(new ToolbarChip(x, row1Y, w, GRAPH_CONTROL_HEIGHT, lbl, modeTooltip(mode),
                    treeMode == mode, ToolbarChip.TONE_DEFAULT, () -> setTreeMode(m, true)));
            x += w + 2;
        }

        if (fullscreenTwoRowToolbar()) {
            // Row 2 in fullscreen: filter chips + mode actions.
            int rx = 16;
            int ry = graphSecondRowTop();
            int rMax = graphRight() - 4;
            for (var value : AelisPlanRows.Filter.values()) {
                var lbl = tr("filter." + value.name().toLowerCase(Locale.ROOT));
                int w = Math.max(28, font.width(lbl) + 10);
                if (rx + w > rMax) break;
                var f = value;
                toolbarChips.add(new ToolbarChip(rx, ry, w, GRAPH_CONTROL_HEIGHT, lbl, null,
                        filter == value, value == AelisPlanRows.Filter.MISSING && hasMissing
                                ? ToolbarChip.TONE_AMBER : ToolbarChip.TONE_DEFAULT,
                        () -> { filter = f; refreshFilter(); rebuildToolbarChips(); }));
                rx += w + 3;
            }
            rx += 4;
            addModeActionChips(rx, ry, rMax);
        } else {
            // Compact mode (or single-row fullscreen): place high-priority mode actions right after mode pills.
            x += 4;
            addModeActionChips(x, row1Y, row1MaxX);
        }
    }

    private void addModeActionChips(int startX, int y, int maxX) {
        int x = startX;
        if (treeMode == TreeMode.GRAPH) {
            boolean horiz = graphOrientation == AelisGraphLayout.Orientation.HORIZONTAL;
            var dirLbl = Component.literal(horiz ? "→" : "↓");
            int dirW = 18;
            if (x + dirW <= maxX) {
                toolbarChips.add(new ToolbarChip(x, y, dirW, GRAPH_CONTROL_HEIGHT, dirLbl,
                        tr(horiz ? "tree.orientation.horizontal_tip" : "tree.orientation.vertical_tip"),
                        horiz, ToolbarChip.TONE_DEFAULT, this::toggleGraphOrientation));
                x += dirW + 3;
            }
            if (inspectorCanFit()) {
                var infoLbl = tr("tree.inspector_toggle");
                int infoW = Math.max(26, font.width(infoLbl) + 8);
                if (x + infoW <= maxX) {
                    toolbarChips.add(new ToolbarChip(x, y, infoW, GRAPH_CONTROL_HEIGHT, infoLbl,
                            tr("tree.inspector_toggle_tip"), isInspectorWanted(), ToolbarChip.TONE_DEFAULT, this::toggleInspector));
                    x += infoW + 3;
                }
            }
            var stockLbl = tr("tree.hide_stored");
            int stockW = Math.max(30, font.width(stockLbl) + 8);
            if (x + stockW <= maxX) {
                toolbarChips.add(new ToolbarChip(x, y, stockW, GRAPH_CONTROL_HEIGHT, stockLbl,
                        tr("tree.hide_stored_tip"), hideStoredBranches, ToolbarChip.TONE_DEFAULT, this::toggleHideStored));
                x += stockW + 3;
            }
            if (!graphMissingNodes.isEmpty()) {
                var missLbl = tr("tree.next_missing");
                int missW = Math.max(28, font.width(missLbl) + 8);
                if (x + missW <= maxX) {
                    toolbarChips.add(new ToolbarChip(x, y, missW, GRAPH_CONTROL_HEIGHT, missLbl,
                            tr("tree.next_missing_tip"), false, ToolbarChip.TONE_AMBER, this::jumpNextMissing));
                    x += missW + 3;
                }
            }
            if (graphFullscreen || !foldedGraphNodes.isEmpty() || !collapsedGraphGroups.isEmpty()) {
                var resetLbl = tr("tree.reset_layout");
                int resetW = Math.max(28, font.width(resetLbl) + 8);
                if (x + resetW <= maxX) {
                    toolbarChips.add(new ToolbarChip(x, y, resetW, GRAPH_CONTROL_HEIGHT, resetLbl,
                            tr("tree.reset_layout_tip"), false, ToolbarChip.TONE_DEFAULT, this::resetGraphLayout));
                }
            }
        } else if (treeMode == TreeMode.OUTLINE) {
            var stockLbl = tr("tree.hide_stored");
            int stockW = Math.max(30, font.width(stockLbl) + 8);
            if (x + stockW <= maxX) {
                toolbarChips.add(new ToolbarChip(x, y, stockW, GRAPH_CONTROL_HEIGHT, stockLbl,
                        tr("tree.hide_stored_tip"), hideStoredBranches, ToolbarChip.TONE_DEFAULT, this::toggleHideStored));
                x += stockW + 3;
            }
            var expLbl = tr("tree.outline.expand_all");
            int expW = Math.max(26, font.width(expLbl) + 8);
            if (x + expW <= maxX) {
                toolbarChips.add(new ToolbarChip(x, y, expW, GRAPH_CONTROL_HEIGHT, expLbl, null,
                        false, ToolbarChip.TONE_DEFAULT, this::expandOutlineLevel));
                x += expW + 2;
            }
            var colLbl = tr("tree.outline.collapse_all");
            int colW = Math.max(26, font.width(colLbl) + 8);
            if (x + colW <= maxX) {
                toolbarChips.add(new ToolbarChip(x, y, colW, GRAPH_CONTROL_HEIGHT, colLbl, null,
                        false, ToolbarChip.TONE_DEFAULT, this::collapseOutline));
                x += colW + 3;
            }
            if (!graphMissingNodes.isEmpty()) {
                var missLbl = tr("tree.next_missing");
                int missW = Math.max(28, font.width(missLbl) + 8);
                if (x + missW <= maxX) {
                    toolbarChips.add(new ToolbarChip(x, y, missW, GRAPH_CONTROL_HEIGHT, missLbl,
                            tr("tree.next_missing_tip"), false, ToolbarChip.TONE_AMBER, this::jumpNextMissing));
                }
            }
        } else if (treeMode == TreeMode.FOCUS) {
            if (!graphMissingNodes.isEmpty()) {
                var missLbl = tr("tree.next_missing");
                int missW = Math.max(28, font.width(missLbl) + 8);
                if (x + missW <= maxX) {
                    toolbarChips.add(new ToolbarChip(x, y, missW, GRAPH_CONTROL_HEIGHT, missLbl,
                            tr("tree.next_missing_tip"), false, ToolbarChip.TONE_AMBER, this::jumpNextMissing));
                }
            }
        }
    }

    private void toggleGraphOrientation() {
        stopGraphDrag();
        graphInteraction.clear();
        graphOrientation = graphOrientation == AelisGraphLayout.Orientation.VERTICAL
                ? AelisGraphLayout.Orientation.HORIZONTAL : AelisGraphLayout.Orientation.VERTICAL;
        rebuildGraphView(true);
        positionGraph(graphFullscreen);
        rebuildToolbarChips();
    }

    private void toggleInspector() {
        if (graphFullscreen) fullscreenInspectorOpen = !fullscreenInspectorOpen;
        else compactInspectorOpen = !compactInspectorOpen;
        rebuildToolbarChips();
    }

    private void toggleHideStored() {
        hideStoredBranches = !hideStoredBranches;
        rebuildOutline();
        rebuildGraphView(true);
        rebuildToolbarChips();
    }

    private void resetGraphLayout() {
        stopGraphDrag();
        graphInteraction.clear();
        foldedGraphNodes.clear();
        collapsedGraphGroups.clear();
        rebuildGraphView(true);
        positionGraph(true);
        rebuildToolbarChips();
    }

    private void expandOutlineLevel() {
        if (graph == null) return;
        int limit = Math.min(graph.keys().size(), outlineExpanded.size() + 64);
        for (var entry : outlineEntries) {
            if (entry.hasChildren() && !entry.expanded() && outlineExpanded.size() < limit) {
                outlineExpanded.add(entry.node());
            }
        }
        rebuildOutline();
    }

    private void collapseOutline() {
        outlineExpanded.clear();
        if (graph != null && !graph.keys().isEmpty()) outlineExpanded.add(graph.root());
        outlineScroll = 0;
        rebuildOutline();
    }

    private void jumpNextMissing() {
        if (graphMissingNodes.isEmpty()) return;
        graphMissingCursor = (graphMissingCursor + 1) % graphMissingNodes.size();
        locateNodeAcrossModes(graphMissingNodes.get(graphMissingCursor));
    }

    private void locateNodeAcrossModes(int node) {
        if (graph == null || node < 0 || node >= graph.keys().size()) return;
        selectGraphNode(node);
        if (treeMode == TreeMode.OUTLINE) {
            AelisGraphOutline.expandPathTo(graph, node, outlineExpanded);
            rebuildOutline();
            scrollToOutlineNode(node);
        } else if (treeMode == TreeMode.FOCUS) {
            focusState.visit(node);
        } else {
            showGraphDependency(node);
        }
    }

    private void scrollToOutlineNode(int node) {
        if (outlineEntries.isEmpty() || node < 0) return;
        for (int i = 0; i < outlineEntries.size(); i++) {
            var e = outlineEntries.get(i);
            if (e.node() == node && !e.sharedRef()) {
                var area = outlineArea();
                int visibleRows = area.visibleRows();
                if (i < outlineScroll || i >= outlineScroll + visibleRows) {
                    outlineScroll = area.scroll(Math.max(0, i - visibleRows / 3));
                }
                return;
            }
        }
    }

    private AelisGraphOutline.Area outlineArea() {
        return new AelisGraphOutline.Area(GRAPH_LEFT, graphCanvasTop(), graphRight(), graphCanvasBottom(),
                outlineEntries.size());
    }

    private AelisGraphFocus.Area focusArea() {
        return new AelisGraphFocus.Area(GRAPH_LEFT, graphCanvasTop(), graphRight(), graphCanvasBottom(),
                graphConsumers.size(), graphDetails.size());
    }

    private void drawTree(GuiGraphics g, int mx, int my) {
        int canvasRight = graphCanvasRight();
        int canvasBottom = graphCanvasBottom();
        int localX = mx - leftPos;
        int localY = my - topPos;
        if (graphFullscreen && imageWidth >= 460) {
            text(g, tr("view.tree"), 16, graphControlsTextY(), AelisGraphStyle.INK);
        }
        for (var chip : toolbarChips) {
            boolean hover = chip.contains(localX, localY);
            drawChip(g, font, chip, hover);
        }
        if (graphArea.inlineHint()) {
            for (int i = 0; i < graphHintLines.size(); i++) {
                g.drawString(font, graphHintLines.get(i), 18, graphHintTop() + i * (font.lineHeight + 1),
                        graph != null && !graph.complete() ? RED : AelisGraphStyle.MUTED, false);
            }
        }
        if (treeMode == TreeMode.GRAPH) {
            drawZoomControls(g, graphZoomRight());
        }
        if (canvasBottom <= graphCanvasTop() + 2) return;

        if (graph == null || graphScene == null) {
            AelisGraphStyle.canvas(g, GRAPH_LEFT, graphCanvasTop(), graphRight(), canvasBottom);
            Component message = tr(graphLayoutFailed ? "tree.unavailable" : "tree.loading");
            int y = graphCanvasTop() + 6;
            for (var line : font.split(message, graphRight() - GRAPH_LEFT - 12)) {
                if (y + font.lineHeight > canvasBottom) break;
                g.drawString(font, line, GRAPH_LEFT + 6, y, AelisGraphStyle.MUTED, false);
                y += font.lineHeight + 1;
            }
            return;
        }

        if (treeMode == TreeMode.OUTLINE) {
            var area = outlineArea();
            int hovered = area.rowAt(localX, localY, outlineScroll);
            AelisGraphOutline.draw(g, minecraft, font, area, outlineScroll, hovered,
                    selectedGraphNode, graphMatches, outlineEntries, graphRows);
            return;
        }

        if (treeMode == TreeMode.FOCUS) {
            if (selectedGraphNode < 0 || !graphRows.containsKey(selectedGraphNode)) {
                selectGraphNode(graph.root());
            }
            var area = focusArea();
            AelisGraphFocus.draw(g, minecraft, font, area, focusState, leftPos, topPos, mx, my,
                    selectedGraphNode, graph, graphDrawing, graphRows,
                    graphCard(selectedGraphNode), graphConsumers, graphDetails);
            return;
        }

        // TreeMode.GRAPH
        AelisGraphStyle.canvas(g, GRAPH_LEFT, graphCanvasTop(), canvasRight, canvasBottom);
        if (graphFullscreen && canvasRight - GRAPH_LEFT >= 210) {
            AelisGraphStyle.panelIcon(g, GRAPH_LEFT + 8, graphCanvasTop() + 7, AelisGraphStyle.VIOLET);
            text(g, AelisGraphStyle.overview(graph, graphViewport.zoom())
                    ? tr("tree.overview") : tr("tree.map"), GRAPH_LEFT + 25, graphCanvasTop() + 8, AelisGraphStyle.MUTED);
        }
        if (graphDrawing == null || graphDrawing.groups().isEmpty()) {
            int y = graphCanvasTop() + 6;
            for (var line : font.split(tr("empty"), canvasRight - GRAPH_LEFT - 12)) {
                if (y + font.lineHeight > canvasBottom) break;
                g.drawString(font, line, GRAPH_LEFT + 6, y, AelisGraphStyle.MUTED, false);
                y += font.lineHeight + 1;
            }
            return;
        }
        g.enableScissor(leftPos + GRAPH_LEFT + 1, topPos + graphCanvasTop() + 1,
                leftPos + canvasRight - 1, topPos + canvasBottom - 1);
        var viewBounds = new AelisGraphInteraction.Bounds(graphViewport.worldX(GRAPH_LEFT),
                graphViewport.worldY(0), (canvasRight - GRAPH_LEFT) / graphViewport.zoom(),
                (canvasBottom - graphCanvasTop()) / graphViewport.zoom());
        g.pose().pushPose();
        g.pose().translate(graphViewport.x(), graphCanvasTop() + graphViewport.y(), 0);
        g.pose().scale((float) graphViewport.zoom(), (float) graphViewport.zoom(), 1);
        var dragged = movedGraphNode && graphInteraction.dragging()
                ? graphInteraction.draggedBox(graphScene.box(selectedGraphNode)) : null;
        graphStyle.draw(g, minecraft, font, graph, graphScene, this::graphCard,
                node -> graphRows.get(node).missing().signum() > 0, selectedGraphNode, graphMatches,
                !largeGraph() && graphFullscreen && canvasRight - GRAPH_LEFT >= 300,
                viewBounds, graphViewport.zoom(), dragged);
        g.pose().popPose();
        if (graphFullscreen) {
            var map = AelisGraphStyle.minimap(graphScene, GRAPH_LEFT, graphCanvasTop(), canvasRight, canvasBottom);
            AelisGraphStyle.drawMinimap(g, map, graphScene,
                    node -> graphRows.get(node).missing().signum() > 0, selectedGraphNode, viewBounds);
        }
        g.disableScissor();
        if (hasGraphInspector()) {
            var inspector = graphInspectorArea();
            int hoveredCon = inspector.consumerAt(localX, localY, graphDetailScroll);
            int hoveredDep = inspector.dependencyAt(localX, localY, graphDetailScroll);
            AelisGraphInspector.draw(g, minecraft, font, inspector, graphDetailScroll, leftPos, topPos,
                    hoveredCon, hoveredDep, selectedGraphNode, graph, graphDrawing, graphRows,
                    graphCard(selectedGraphNode), graphCycleRoles.role(selectedGraphNode),
                    graphConsumers, graphDetails);
        }
    }

    private static void drawChip(GuiGraphics g, Font font, ToolbarChip chip, boolean hover) {
        int fill;
        int border;
        int ink;
        if (chip.tone() == ToolbarChip.TONE_AMBER) {
            fill = chip.active() ? 0xFFFFE5C8 : hover ? 0xFFFFE9CF : 0xFFFFF4E6;
            border = chip.active() || hover ? AelisGraphStyle.AMBER_BRIGHT : 0xFFD9AE84;
            ink = AelisGraphStyle.AMBER;
        } else if (chip.active()) {
            fill = 0xFFE6D8F6;
            border = AelisGraphStyle.VIOLET;
            ink = AelisGraphStyle.VIOLET;
        } else {
            fill = hover ? 0xFFEEE6F8 : 0xFFF8F4FC;
            border = hover ? AelisGraphStyle.VIOLET : AelisGraphStyle.BORDER;
            ink = AelisGraphStyle.INK;
        }
        AelisGraphStyle.rounded(g, chip.x(), chip.y(), chip.x() + chip.width(), chip.y() + chip.height(), fill, border);
        int textW = font.width(chip.label());
        int tx = chip.x() + Math.max(2, (chip.width() - textW) / 2);
        int ty = chip.y() + (chip.height() - font.lineHeight + 1) / 2;
        AelisGraphStyle.clipped(g, font, chip.label().getString(), tx, ty, chip.width() - 4, ink);
    }

    private int graphInspectorLeft() { return graphCanvasRight() + GRAPH_INSPECTOR_GAP; }

    private AelisGraphInspector.Area graphInspectorArea() {
        return AelisGraphInspector.area(font, graphInspectorLeft(), graphCanvasTop(), graphRight(), graphCanvasBottom(),
                graphFullscreen, graphRows.get(selectedGraphNode), graphConsumers.size(), graphDetails.size(),
                graphCycleRoles.role(selectedGraphNode));
    }

    private void drawZoomControls(GuiGraphics g, int right) {
        int x = right - GRAPH_ZOOM_WIDTH;
        int y = graphControlsTop();
        graphControl(g, font, Component.literal("−"), x, y, 18, false);
        long percentage = Math.round(graphViewport.zoom() * 100);
        graphControl(g, font, Component.literal(percentage == 0 ? "<1%" : percentage + "%"), x + 20, y, 34, false);
        graphControl(g, font, Component.literal("+"), x + 56, y, 18, false);
    }

    private static void graphControl(GuiGraphics g, Font font, Component label, int x, int y, int width, boolean highlighted) {
        AelisGraphStyle.rounded(g, x, y, x + width, y + GRAPH_CONTROL_HEIGHT,
                highlighted ? 0xFFE9DDF5 : 0xFFF8F4FC, highlighted ? AelisGraphStyle.VIOLET : AelisGraphStyle.BORDER);
        g.drawString(font, label, x + (width - font.width(label)) / 2,
                y + (GRAPH_CONTROL_HEIGHT - font.lineHeight + 1) / 2, AelisGraphStyle.INK, false);
    }

    private void refreshFilter() {
        stopGraphDrag();
        visible = AelisPlanRows.filter(rows, filter, query);
        scroll = 0;
        if (graph != null) {
            updateGraphMatches();
            rebuildOutline();
            if (!largeGraph()) rebuildGraphView(true);
        }
        filterButtons.forEach((value, button) -> button.selected = value == filter);
    }

    private boolean canStart() {
        var plan = menu.getPlan();
        return AelisPlanRows.canStart(plan != null, plan != null && plan.isSimulation(), menu.hasNoCPU());
    }

    private boolean forceStartRequested() {
        return menu.getPlan() != null && !canStart() && hasShiftDown()
                && ((AelisCalculationPathMenuBridge) menu).molecularmanipulator$getCalculationPath()
                        == AelisCalculationPath.AELIS;
    }

    private void startSafely() {
        if (canStart()) menu.startJob();
        else if (forceStartRequested()) ((ForceCraftingMenuBridge) menu).appliedenhancements$startForced();
    }

    private void bookmarkMissing() {
        var keys = rows.stream().filter(row -> row.missing().signum() > 0)
                .map(AelisPlanRows.Row::key).distinct().toList();
        if (keys.isEmpty() || !OptionalPlanBookmarks.available()) return;
        var result = OptionalPlanBookmarks.add(keys);
        if (minecraft.player != null) {
            minecraft.player.displayClientMessage(tr("bookmark_added", result.added()), true);
            if (result.unsupported() > 0) minecraft.player.displayClientMessage(
                    tr("bookmark_unsupported", result.unsupported()), false);
        }
    }

    private Component status() {
        var plan = menu.getPlan();
        if (plan == null && menu instanceof CraftingCalculationProgressMenuBridge bridge) {
            var phase = bridge.molecularmanipulator$getCalculationProgress().phase();
            return switch (phase) {
                case FAILED -> tr("failed");
                case CANCELLED -> tr("cancelled");
                case COMPLETED -> tr("receiving");
                default -> tr("waiting");
            };
        }
        return tr(plan == null ? "waiting" : plan.isSimulation() ? "missing" : menu.hasNoCPU() ? "no_cpu" : "ready");
    }

    @Override
    public void drawBG(GuiGraphics g, int ox, int oy, int mx, int my, float partialTicks) {
        g.pose().pushPose();
        g.pose().translate(ox, oy, 0);
        if (graphFullscreen) {
            bevel(g, 0, 0, imageWidth, imageHeight, 0xFFC3C2D1, false);
            g.fill(12, graphToolbarTop(), layout.tableRight() - 1, graphPanelBottom(), 0xFFE0DCEA);
            g.pose().popPose();
            return;
        }
        g.fill(2, 3, imageWidth + 2, imageHeight + 3, 0x70000000);
        bevel(g, 0, 0, imageWidth, imageHeight, 0xFFC3C2D1, false);
        g.fill(4, 4, imageWidth - 4, 37, 0xFFCDCCDA);
        g.fill(10, 37, imageWidth - 10, 38, 0xFF9592A9);
        bevel(g, 10, 42, imageWidth - 20, 27, 0xFFB5B4C6, true);
        bevel(g, 10, 74, layout.tableRight() - 10, layout.footerTop() - 78, 0xFFAEADBF, true);
        g.fill(13, 97, layout.tableRight() - 3, 108, 0xFF9897AB);
        bevel(g, 10, layout.footerTop(), imageWidth - 20, AelisPlanLayout.FOOTER_HEIGHT, 0xFFB6B5C7, true);
        if (view == View.TREE) {
            g.fill(14, graphToolbarTop(), layout.tableRight() - 2, graphPanelBottom(), 0xFFE0DCEA);
        }
        g.pose().popPose();
    }

    @Override
    public void drawFG(GuiGraphics g, int ox, int oy, int mx, int my) {
        if (graphFullscreen) {
            drawTree(g, mx, my);
            return;
        }
        drawMark(g, 14, 10);
        text(g, tr("title"), 46, 11, INK);
        var path = ((AelisCalculationPathMenuBridge) menu).molecularmanipulator$getCalculationPath();
        text(g, tr(path == AelisCalculationPath.AE2_FALLBACK ? "subtitle_fallback" : "subtitle"), 46, 24, MUTED);
        right(g, status(), imageWidth - 15, 17, menu.getPlan() == null ? MUTED : canStart() ? GREEN : RED);
        if (menu.getPlan() == null) {
            drawCalculating(g);
            return;
        }
        var bridge = (AelisCalculationPathMenuBridge) menu;
        var plan = menu.getPlan();
        BigInteger bytes = bridge.appliedenhancements$getBigIntegerBytes();
        if (bytes == null) bytes = BigInteger.valueOf(plan.getUsedBytes());
        text(g, tr("storage", CraftingStorageFormatter.formatBytes(bytes)), 18, 51, INK);
        right(g, tr("materials", rows.size()), imageWidth - 18, 51, INK);
        if (view == View.TREE) {
            drawTree(g, mx, my);
            return;
        }
        var columns = layout.columns(cyclicColumn);
        int end = columns.right();
        text(g, tr("material"), 18, 99, INK);
        right(g, tr("demand"), columns.demandRight(), 99, INK);
        right(g, tr("stored"), columns.storedRight(), 99, INK);
        right(g, tr("craft"), columns.craftRight(), 99, INK);
        if (cyclicColumn) right(g, tr("cyclic_craft"), end, 99, CYCLIC_INK);
        int localX = mx - ox;
        int localY = my - oy;
        for (int i = 0; i < layout.visibleRows() && scroll + i < visible.size(); i++) {
            var row = visible.get(scroll + i);
            int y = AelisPlanLayout.ROW_TOP + i * AelisPlanLayout.ROW_HEIGHT;
            boolean hover = localX >= 14 && localX < end + 3 && localY >= y && localY < y + 22;
            boolean missing = row.missing().signum() > 0;
            int background = missing ? (hover ? MISSING_BACKGROUND_HOVER : MISSING_BACKGROUND)
                    : hover ? 0xFFDCD5E6 : i % 2 == 0 ? 0xFFC6C5D4 : 0xFFBDBCCD;
            g.fill(14, y, end + 3, y + 22, background);
            if (missing) g.fill(14, y + 1, 16, y + 21, RED);
            else if (row.cyclic().signum() > 0) g.fill(14, y + 1, 16, y + 21, PINK);
            AEKeyRendering.drawInGui(minecraft, g, 19, y + 3, row.key());
            clipped(g, Component.literal(row.name()), 40, y + 7, columns.nameWidth(), INK);
            amount(g, row.key(), row.demand(), columns.demandRight(), y + 7, INK);
            amount(g, row.key(), row.stored(), columns.storedRight(), y + 7, MUTED);
            amount(g, row.key(), row.craft(), columns.craftRight(), y + 7, row.craft().signum() > 0 ? INK : MUTED);
            if (cyclicColumn) amount(g, row.key(), row.cyclic(), end, y + 7,
                    row.cyclic().signum() > 0 ? CYCLIC_INK : MUTED);
        }
        if (visible.isEmpty()) {
            clipped(g, tr("empty"), 20, 125, layout.tableRight() - 40, MUTED);
        }
        drawScroll(g);
        int countY = layout.footerTop() - 14;
        if (countY >= layout.rowsBottom() + 2) {
            text(g, tr("shown", visible.size(), rows.size()), 18, countY, MUTED);
        }
    }

    private void drawCalculating(GuiGraphics g) {
        Component label = status();
        int barWidth = layout.tableRight() - 40;
        int filled = -1;
        if (menu instanceof CraftingCalculationProgressMenuBridge bridge) {
            var progress = bridge.molecularmanipulator$getCalculationProgress();
            if (progress.generation() != 0 && progress.phase().terminal()) {
                clipped(g, label, 20, 125, barWidth, MUTED);
                return;
            }
            if (progress.active() && ServerConfigSyncState.isProgressDisplayEnabled(menu)) {
                label = CraftingPathPresentation.progressTitle(progress);
                if (progress.hasKnownTotal()) {
                    filled = progress.totalUnits() == 0 ? barWidth : (int) Math.min(barWidth,
                            (double) progress.completedUnits() * barWidth / progress.totalUnits());
                }
            }
        }
        clipped(g, label, 20, 125, barWidth, MUTED);
        g.fill(20, 141, 20 + barWidth, 144, 0xFF858297);
        if (filled >= 0) {
            g.fill(20, 141, 20 + filled, 144, PINK);
        } else {
            int travel = barWidth - 32;
            long phase = (Util.getMillis() / 18L) % (travel * 2L);
            int x = 20 + (int) (phase <= travel ? phase : travel * 2L - phase);
            g.fill(x, 141, x + 32, 144, PINK);
        }
    }

    private void drawScroll(GuiGraphics g) {
        int x = layout.tableRight() - 8;
        int h = layout.rowsBottom() - AelisPlanLayout.ROW_TOP;
        g.fill(x, AelisPlanLayout.ROW_TOP, x + 4, layout.rowsBottom(), 0xFF858297);
        if (visible.size() <= layout.visibleRows()) return;
        int thumb = Math.max(12, h * layout.visibleRows() / visible.size());
        int y = AelisPlanLayout.ROW_TOP + (h - thumb) * scroll / (visible.size() - layout.visibleRows());
        g.fill(x, y, x + 4, y + thumb, 0xFFF0CADF);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partialTicks) {
        super.render(g, mx, my, partialTicks);
        if (minecraft.screen != this) return;
        int localX = mx - leftPos;
        int localY = my - topPos;
        if (view == View.TREE) {
            for (var chip : toolbarChips) {
                if (chip.tooltip() != null && chip.contains(localX, localY)) {
                    g.renderTooltip(font, chip.tooltip(), mx, my);
                    return;
                }
            }
        }
        var row = hoveredMaterialRow(mx, my);
        if (row == null) return;
        var tooltip = new ArrayList<>(AEKeyRendering.getTooltip(row.key()));
        for (var value : List.of(Map.entry("demand", row.demand()), Map.entry("stored", row.stored()),
                Map.entry("craft", row.craft()), Map.entry("missing_amount", row.missing()),
                Map.entry("cyclic_amount", row.cyclic()))) {
            tooltip.add(tr("tooltip." + value.getKey(), CraftingPlanAmountFormatter.format(
                    row.key(), value.getValue(), AmountFormat.FULL)).withStyle(ChatFormatting.GRAY));
        }
        if (view == View.TREE && graph != null) {
            int hoveredNode = findNodeByKey(row.key());
            var role = hoveredNode >= 0 ? graphCycleRoles.role(hoveredNode) : null;
            if (role != null && role.hasSeedNumbers()) {
                tooltip.add(tr("tree.cycle.tooltip_seed_borrowed", CraftingPlanAmountFormatter.format(
                        row.key(), role.seedRequired(), AmountFormat.FULL)).withStyle(ChatFormatting.AQUA));
                tooltip.add(tr("tree.cycle.tooltip_seed_retained", CraftingPlanAmountFormatter.format(
                        row.key(), role.retained(), AmountFormat.FULL)).withStyle(ChatFormatting.GREEN));
                if (role.seedShortfall().signum() > 0) {
                    tooltip.add(tr("tree.cycle.tooltip_seed_shortfall", CraftingPlanAmountFormatter.format(
                            row.key(), role.seedShortfall(), AmountFormat.FULL)).withStyle(ChatFormatting.GOLD));
                }
            }
        }
        if (view == View.LIST && menu.getPlan() != null) {
            tooltip.add(tr("tree.locate_in_tree_tip").withStyle(ChatFormatting.DARK_PURPLE));
        } else if (view == View.TREE && treeMode == TreeMode.OUTLINE) {
            int idx = outlineArea().rowAt(localX, localY, outlineScroll);
            if (idx >= 0 && outlineEntries.get(idx).sharedRef()) {
                tooltip.add(tr("tree.outline.shared_tip").withStyle(ChatFormatting.DARK_PURPLE));
            }
        }
        g.renderComponentTooltip(font, tooltip, mx, my);
    }

    private AelisPlanRows.Row<AEKey> hoveredMaterialRow(double mx, double my) {
        if (view == View.LIST) return rowUnderMouse(mx, my);
        if (graph == null) return null;
        double localX = mx - leftPos;
        double localY = my - topPos;
        if (treeMode == TreeMode.OUTLINE) {
            int idx = outlineArea().rowAt(localX, localY, outlineScroll);
            return idx >= 0 ? graphRows.get(outlineEntries.get(idx).node()) : null;
        }
        if (treeMode == TreeMode.FOCUS) {
            var area = focusArea();
            int up = area.upstreamAt(localX, localY, focusState.upstreamScroll);
            if (up >= 0) return graphRows.get(graphConsumers.get(up).consumer());
            int down = area.downstreamAt(localX, localY, focusState.downstreamScroll);
            if (down >= 0) return graphRows.get(graphDetails.get(down).input());
            if (localX >= area.centerLeft() && localX < area.centerRight()
                    && localY >= area.colTop() && localY < area.locateBtnTop()) {
                return graphRows.get(selectedGraphNode);
            }
            return null;
        }
        // TreeMode.GRAPH
        if (inGraphInspector(mx, my)) {
            var inspector = graphInspectorArea();
            int conIdx = inspector.consumerAt(localX, localY, graphDetailScroll);
            if (conIdx >= 0) return graphRows.get(graphConsumers.get(conIdx).consumer());
            int depIdx = inspector.dependencyAt(localX, localY, graphDetailScroll);
            if (depIdx >= 0) return graphRows.get(graphDetails.get(depIdx).input());
            if (inspector.overviewAt(localY, graphDetailScroll)
                    && (hasShiftDown() || localY + inspector.scroll(graphDetailScroll) < inspector.statTitleY())) {
                return graphRows.get(selectedGraphNode);
            }
            return null;
        }
        return treeRowUnderMouse(mx, my);
    }

    private AelisPlanRows.Row<AEKey> rowUnderMouse(double mx, double my) {
        double x = mx - leftPos;
        double y = my - topPos;
        if (x < 14 || x >= layout.tableRight() - 11 || y < AelisPlanLayout.ROW_TOP
                || y >= layout.rowsBottom()) return null;
        int index = scroll + (int) (y - AelisPlanLayout.ROW_TOP) / AelisPlanLayout.ROW_HEIGHT;
        return index < visible.size() ? visible.get(index) : null;
    }

    @Override
    public StackWithBounds getStackUnderMouse(double mx, double my) {
        if (view == View.TREE) {
            if (treeMode == TreeMode.GRAPH) {
                var box = treeNodeUnderMouse(mx, my);
                var row = box == null ? null : treeRow(box);
                if (row == null) return null;
                double x = leftPos + graphViewport.x() + box.x() * graphViewport.zoom();
                double y = topPos + graphCanvasTop() + graphViewport.y() + box.y() * graphViewport.zoom();
                int left = (int) Math.max(leftPos + 14, Math.floor(x));
                int top = (int) Math.max(topPos + graphCanvasTop(), Math.floor(y));
                int right = (int) Math.min(leftPos + graphCanvasRight(),
                        Math.ceil(x + box.width() * graphViewport.zoom()));
                int bottom = (int) Math.min(topPos + graphCanvasBottom(),
                        Math.ceil(y + box.height() * graphViewport.zoom()));
                return new StackWithBounds(new GenericStack(row.key(), 1),
                        new Rect2i(left, top, Math.max(1, right - left), Math.max(1, bottom - top)));
            }
            var row = hoveredMaterialRow(mx, my);
            if (row == null) return null;
            return new StackWithBounds(new GenericStack(row.key(), 1),
                    new Rect2i((int) mx - 8, (int) my - 8, 16, 16));
        }
        var row = rowUnderMouse(mx, my);
        if (row == null) return null;
        int y = topPos + AelisPlanLayout.ROW_TOP
                + ((int) (my - topPos) - AelisPlanLayout.ROW_TOP) / AelisPlanLayout.ROW_HEIGHT * AelisPlanLayout.ROW_HEIGHT;
        return new StackWithBounds(new GenericStack(row.key(), 1),
                new Rect2i(leftPos + 14, y, layout.tableRight() - 25, AelisPlanLayout.ROW_HEIGHT));
    }

    private AelisPlanRows.Row<AEKey> treeRowUnderMouse(double mx, double my) {
        var box = treeNodeUnderMouse(mx, my);
        return box == null ? null : treeRow(box);
    }

    private AelisPlanRows.Row<AEKey> treeRow(AelisGraphLayout.Box box) {
        return graphRows.get(box.node());
    }

    private AelisGraphLayout.Box treeNodeUnderMouse(double mx, double my) {
        if (graphScene == null || !inGraphCanvas(mx, my) || graphInteraction.dragging()
                || AelisGraphStyle.overview(graph, graphViewport.zoom())) return null;
        if (graphFullscreen) {
            var map = AelisGraphStyle.minimap(graphScene, GRAPH_LEFT, graphCanvasTop(), graphCanvasRight(), graphCanvasBottom());
            if (map != null && map.contains(mx - leftPos, my - topPos)) return null;
        }
        return graphScene.nodeAt(graphViewport.worldX(mx - leftPos), graphViewport.worldY(my - topPos - graphCanvasTop()));
    }

    private boolean inGraphCanvas(double mx, double my) {
        return mx >= leftPos + GRAPH_LEFT && mx < leftPos + graphCanvasRight()
                && my >= topPos + graphCanvasTop() && my < topPos + graphCanvasBottom();
    }

    private boolean inGraphInspector(double mx, double my) {
        return view == View.TREE && hasGraphInspector() && mx >= leftPos + graphInspectorLeft()
                && mx < leftPos + graphRight() && my >= topPos + graphCanvasTop() && my < topPos + graphCanvasBottom();
    }

    private void showGraphDependency(int node) {
        if (graphScene == null || pendingGraphView != null) return;
        selectGraphNode(node);
        var cycle = graphScene.cycle(node);
        boolean needsRebuild = false;
        if (graphScene.box(node) == null && cycle == null) {
            if (!foldedGraphNodes.isEmpty()) { foldedGraphNodes.clear(); needsRebuild = true; }
            if (hideStoredBranches) { hideStoredBranches = false; needsRebuild = true; }
            if (filter != AelisPlanRows.Filter.ALL || !query.isEmpty()) {
                filter = AelisPlanRows.Filter.ALL;
                query = "";
                if (!search.getValue().isEmpty()) search.setValue("");
                else refreshFilter();
                cycle = graphScene.cycle(node);
                needsRebuild = false; // refreshFilter already rebuilt
            }
        }
        if (cycle != null && cycle.group().collapsed()) {
            collapsedGraphGroups.remove(cycle.group().id());
            needsRebuild = true;
        }
        if (needsRebuild) {
            locateWhenReady = node;
            rebuildGraphView(true);
            rebuildToolbarChips();
        } else {
            focusGraphNode(node);
        }
    }

    private void focusGraphNode(int node) {
        var box = graphScene.box(node);
        if (box != null) graphViewport.place(Math.max(.65, graphViewport.zoom()), graphCenterX(), graphCenterY(),
                box.x() + box.width() / 2.0, box.y() + box.height() / 2.0);
    }

    private void locateGraphMatch(boolean backwards) {
        if (graphSearchResults.isEmpty() || graphScene == null || pendingGraphView != null) return;
        int count = graphSearchResults.size();
        graphMatchIndex = graphMatchIndex < 0 ? (backwards ? count - 1 : 0)
                : Math.floorMod(graphMatchIndex + (backwards ? -1 : 1), count);
        locateNodeAcrossModes(graphSearchResults.get(graphMatchIndex));
    }

    private void zoomGraph(boolean in, double x, double y) {
        double factor = graphViewport.zoom() < .1 ? 1.5 : 1.1;
        graphViewport.zoom(in ? factor : 1 / factor, x, y);
    }

    private void panToMinimapPoint(AelisGraphStyle.Minimap map, double localX, double localY) {
        if (map == null) return;
        graphViewport.place(graphViewport.zoom(), graphCenterX(), graphCenterY(),
                map.worldX(localX), map.worldY(localY));
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double dy) {
        if (view == View.TREE && dy != 0) {
            double localX = mx - leftPos;
            double localY = my - topPos;
            if (treeMode == TreeMode.OUTLINE) {
                var area = outlineArea();
                if (localX >= area.left() && localX < area.right() && localY >= area.top() && localY < area.bottom()) {
                    outlineScroll = area.scroll(outlineScroll - (int) Math.signum(dy) * 3);
                    return true;
                }
            } else if (treeMode == TreeMode.FOCUS) {
                var area = focusArea();
                if (area.inUpstream(localX, localY)) {
                    focusState.upstreamScroll = area.clampUpstream(focusState.upstreamScroll - (int) Math.signum(dy) * 25);
                    return true;
                }
                if (area.inDownstream(localX, localY)) {
                    focusState.downstreamScroll = area.clampDownstream(focusState.downstreamScroll - (int) Math.signum(dy) * 25);
                    return true;
                }
            } else {
                if (inGraphInspector(mx, my)) {
                    var inspector = graphInspectorArea();
                    graphDetailScroll = inspector.scroll(inspector.scroll(graphDetailScroll) - (int) Math.signum(dy) * 24);
                    return true;
                }
                if (mx >= leftPos + 14 && mx < leftPos + layout.tableRight()
                        && my >= topPos + graphToolbarTop() && my < topPos + graphPanelBottom() + 4) {
                    if (!graphInteraction.dragging()) zoomGraph(dy > 0, localX, localY - graphCanvasTop());
                    return true;
                }
            }
        }
        if (mx >= leftPos + 10 && mx < leftPos + layout.tableRight()
                && my >= topPos + 74 && my < topPos + layout.footerTop()) {
            scroll = AelisPlanRows.clampScroll(scroll - (int) Math.signum(dy) * 3, visible.size(), layout.visibleRows());
            return true;
        }
        return super.mouseScrolled(mx, my, dy);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        double localX = mx - leftPos;
        double localY = my - topPos;

        // Right-click a material row in LIST view to jump straight to that node in Craft Tree!
        if (view == View.LIST && button == 1 && menu.getPlan() != null) {
            var row = rowUnderMouse(mx, my);
            if (row != null) {
                pendingLocateKey = row.key();
                setView(View.TREE);
                if (graph != null) {
                    int node = findNodeByKey(pendingLocateKey);
                    pendingLocateKey = null;
                    if (node >= 0) locateNodeAcrossModes(node);
                }
                return true;
            }
        }

        if (view == View.TREE && button == 0) {
            // Toolbar chips.
            for (var chip : toolbarChips) {
                if (chip.contains(localX, localY)) {
                    chip.action().run();
                    return true;
                }
            }
            // Zoom controls (Graph mode).
            if (treeMode == TreeMode.GRAPH) {
                int zoomX = leftPos + graphZoomRight() - GRAPH_ZOOM_WIDTH;
                int zoomY = topPos + graphControlsTop();
                if (my >= zoomY && my < zoomY + GRAPH_CONTROL_HEIGHT && mx >= zoomX && mx < zoomX + 18) {
                    zoomGraph(false, graphCenterX(), graphCenterY());
                    return true;
                }
                if (my >= zoomY && my < zoomY + GRAPH_CONTROL_HEIGHT && mx >= zoomX + 56 && mx < zoomX + 74) {
                    zoomGraph(true, graphCenterX(), graphCenterY());
                    return true;
                }
                if (my >= zoomY && my < zoomY + GRAPH_CONTROL_HEIGHT && mx >= zoomX + 20 && mx < zoomX + 54) {
                    positionGraph(true);
                    return true;
                }
                if (inGraphInspector(mx, my)) {
                    var inspector = graphInspectorArea();
                    int conIdx = inspector.consumerAt(localX, localY, graphDetailScroll);
                    if (conIdx >= 0) {
                        showGraphDependency(graphConsumers.get(conIdx).consumer());
                        return true;
                    }
                    int depIdx = inspector.dependencyAt(localX, localY, graphDetailScroll);
                    if (depIdx >= 0) {
                        showGraphDependency(graphDetails.get(depIdx).input());
                        return true;
                    }
                    return true;
                }
            } else if (treeMode == TreeMode.OUTLINE && graph != null) {
                var area = outlineArea();
                int idx = area.rowAt(localX, localY, outlineScroll);
                if (idx >= 0) {
                    var entry = outlineEntries.get(idx);
                    long now = Util.getMillis();
                    boolean dblClick = idx == lastClickedOutlineRow && now - lastClickedOutlineTime < 350;
                    lastClickedOutlineRow = idx;
                    lastClickedOutlineTime = now;
                    if (entry.sharedRef()) {
                        selectGraphNode(entry.node());
                        outlineScroll = area.scroll(Math.max(0, entry.firstRowIndex() - area.visibleRows() / 3));
                        return true;
                    }
                    selectGraphNode(entry.node());
                    if (entry.hasChildren() && (area.chevronAt(localX, entry) || dblClick)) {
                        if (!outlineExpanded.add(entry.node())) outlineExpanded.remove(entry.node());
                        rebuildOutline();
                    }
                    return true;
                }
            } else if (treeMode == TreeMode.FOCUS && graph != null) {
                var area = focusArea();
                int crumb = AelisGraphFocus.crumbAt(font, area, focusState, graph.root(), graphRows, localX, localY);
                if (crumb >= 0) {
                    int node = focusState.jumpCrumb(crumb);
                    if (node >= 0) selectGraphNode(node);
                    return true;
                }
                int up = area.upstreamAt(localX, localY, focusState.upstreamScroll);
                if (up >= 0) {
                    selectGraphNode(graphConsumers.get(up).consumer());
                    return true;
                }
                int down = area.downstreamAt(localX, localY, focusState.downstreamScroll);
                if (down >= 0) {
                    selectGraphNode(graphDetails.get(down).input());
                    return true;
                }
                if (area.inLocateButton(localX, localY) && selectedGraphNode >= 0) {
                    setTreeMode(TreeMode.GRAPH, true);
                    showGraphDependency(selectedGraphNode);
                    return true;
                }
            }
        }

        // Graph canvas interactions.
        if (view == View.TREE && treeMode == TreeMode.GRAPH && button == 0 && graphScene != null
                && pendingGraphView == null && inGraphCanvas(mx, my)) {
            if (graphFullscreen) {
                var map = AelisGraphStyle.minimap(graphScene, GRAPH_LEFT, graphCanvasTop(),
                        graphCanvasRight(), graphCanvasBottom());
                if (map != null && map.contains(localX, localY)) {
                    draggingMinimap = true;
                    panToMinimapPoint(map, localX, localY);
                    return true;
                }
            }
            double wx = graphViewport.worldX(localX);
            double wy = graphViewport.worldY(localY - graphCanvasTop());
            var node = graphScene.nodeAt(wx, wy);
            if (node != null) {
                long now = Util.getMillis();
                boolean dblClick = node.node() == lastClickedGraphNode && now - lastClickedGraphTime < 350;
                lastClickedGraphNode = node.node();
                lastClickedGraphTime = now;
                selectGraphNode(node.node());
                if (AelisGraphStyle.overview(graph, graphViewport.zoom())) {
                    focusGraphNode(node.node());
                } else if (graphScene.foldBadgeAt(node, wx, wy) || (dblClick && graphScene.canFoldNode(node.node()))) {
                    if (!foldedGraphNodes.add(node.node())) foldedGraphNodes.remove(node.node());
                    rebuildGraphView(true);
                    rebuildToolbarChips();
                } else {
                    graphInteraction.beginDrag(node, wx, wy);
                }
                draggingGraph = false;
                return true;
            }
            var group = graphScene.cycleAt(wx, wy);
            if (group != null) {
                int id = group.id();
                var b = graphScene.cycleBounds(id);
                if (AelisGraphStyle.overview(graph, graphViewport.zoom())) {
                    graphViewport.place(.65, graphCenterX(), 8, b.x() + b.width() / 2, b.y());
                } else {
                    if (!collapsedGraphGroups.add(id)) collapsedGraphGroups.remove(id);
                    rebuildGraphView(true);
                    rebuildToolbarChips();
                }
                return true;
            }
        }
        if (view == View.TREE && treeMode == TreeMode.GRAPH && button == 0 && inGraphCanvas(mx, my)) {
            draggingGraph = true;
            graphLastX = mx;
            graphLastY = my;
            return true;
        }
        if (view == View.LIST && button == 0 && visible.size() > layout.visibleRows()
                && mx >= leftPos + layout.tableRight() - 10 && mx < leftPos + layout.tableRight() - 2
                && my >= topPos + AelisPlanLayout.ROW_TOP && my < topPos + layout.rowsBottom()) {
            draggingScroll = true;
            scrollToMouse(my);
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (view == View.TREE && treeMode == TreeMode.GRAPH && draggingMinimap && button == 0) {
            var map = AelisGraphStyle.minimap(graphScene, GRAPH_LEFT, graphCanvasTop(),
                    graphCanvasRight(), graphCanvasBottom());
            panToMinimapPoint(map, mx - leftPos, my - topPos);
            return true;
        }
        if (view == View.TREE && treeMode == TreeMode.GRAPH && graphInteraction.dragging() && button == 0) {
            if (graphInteraction.dragTo(graphViewport.worldX(mx - leftPos),
                    graphViewport.worldY(my - topPos - graphCanvasTop()))) {
                if (largeGraph()) movedGraphNode = true;
                else rebuildGraphView(false);
            }
            return true;
        }
        if (view == View.TREE && treeMode == TreeMode.GRAPH && draggingGraph && button == 0) {
            graphViewport.pan(mx - graphLastX, my - graphLastY);
            graphLastX = mx;
            graphLastY = my;
            return true;
        }
        if (draggingScroll && button == 0) { scrollToMouse(my); return true; }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (button == 0 && (draggingGraph || draggingMinimap || graphInteraction.dragging())) {
            stopGraphDrag();
            return true;
        }
        if (button == 0 && draggingScroll) { draggingScroll = false; return true; }
        return super.mouseReleased(mx, my, button);
    }

    private void scrollToMouse(double my) {
        int h = layout.rowsBottom() - AelisPlanLayout.ROW_TOP;
        int thumb = Math.max(12, h * layout.visibleRows() / visible.size());
        double ratio = (my - topPos - AelisPlanLayout.ROW_TOP - thumb / 2.0) / Math.max(1, h - thumb);
        scroll = AelisPlanRows.clampScroll((int) Math.round(ratio * (visible.size() - layout.visibleRows())),
                visible.size(), layout.visibleRows());
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (graphFullscreen && key == GLFW.GLFW_KEY_ESCAPE) {
            setGraphFullscreen(false);
            return true;
        }
        if (search != null && search.visible && search.isFocused()) {
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                setFocused(null);
                search.setFocused(false);
            } else if (view == View.TREE && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) {
                locateGraphMatch(hasShiftDown());
            } else {
                search.keyPressed(key, scanCode, modifiers);
            }
            return true;
        }
        if (view == View.TREE && treeMode == TreeMode.OUTLINE && !outlineEntries.isEmpty()) {
            if (key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_DOWN) {
                int currentIdx = -1;
                for (int i = 0; i < outlineEntries.size(); i++) {
                    if (outlineEntries.get(i).node() == selectedGraphNode && !outlineEntries.get(i).sharedRef()) {
                        currentIdx = i;
                        break;
                    }
                }
                int nextIdx = currentIdx < 0 ? 0
                        : net.minecraft.util.Mth.clamp(currentIdx + (key == GLFW.GLFW_KEY_DOWN ? 1 : -1), 0, outlineEntries.size() - 1);
                selectGraphNode(outlineEntries.get(nextIdx).node());
                scrollToOutlineNode(selectedGraphNode);
                return true;
            }
            if (key == GLFW.GLFW_KEY_LEFT && selectedGraphNode >= 0) {
                if (outlineExpanded.remove(selectedGraphNode)) rebuildOutline();
                return true;
            }
            if (key == GLFW.GLFW_KEY_RIGHT && selectedGraphNode >= 0) {
                if (outlineExpanded.add(selectedGraphNode)) rebuildOutline();
                return true;
            }
        }
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            if (!graphFullscreen) startSafely();
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    private void amount(GuiGraphics g, AEKey key, BigInteger amount, int end, int y, int color) {
        var label = Component.literal(CraftingPlanAmountFormatter.format(key, amount, AmountFormat.SLOT));
        int w = Math.min(44, font.width(label));
        clipped(g, label, end - w, y, w, color);
    }

    private void clipped(GuiGraphics g, Component value, int x, int y, int maxWidth, int color) {
        if (maxWidth <= 0) return;
        String text = value.getString();
        if (font.width(text) > maxWidth) text = font.plainSubstrByWidth(text, Math.max(0, maxWidth - font.width("…"))) + "…";
        g.drawString(font, text, x, y, color, false);
    }

    private void text(GuiGraphics g, Component value, int x, int y, int color) {
        g.drawString(font, value, x, y, color, false);
    }

    private void right(GuiGraphics g, Component value, int end, int y, int color) {
        text(g, value, end - font.width(value), y, color);
    }

    private static MutableComponent tr(String key, Object... values) { return Component.translatable(PREFIX + key, values); }

    private static void bevel(GuiGraphics g, int x, int y, int w, int h, int color, boolean inset) {
        g.fill(x, y, x + w, y + h, 0xFF555366);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, color);
        int light = inset ? 0xFF8C899F : 0xFFF1EEF7;
        int dark = inset ? 0xFFE2DFEE : 0xFF858196;
        g.fill(x + 1, y + 1, x + w - 1, y + 2, light);
        g.fill(x + 1, y + 1, x + 2, y + h - 1, light);
        g.fill(x + 2, y + h - 2, x + w - 1, y + h - 1, dark);
        g.fill(x + w - 2, y + 2, x + w - 1, y + h - 1, dark);
    }

    private static void drawMark(GuiGraphics g, int x, int y) {
        g.blit(MARK, x, y, 24, 24, 0.0F, 0.0F, 48, 48, 48, 48);
    }

    /** Center short-button labels without vanilla's extra one-pixel downward bias. */
    private static class PlanButton extends Button {
        private PlanButton(int x, int y, int width, int height, Component label, Runnable action) {
            super(x, y, width, height, label, ignored -> action.run(), DEFAULT_NARRATION);
        }

        @Override
        public void renderString(GuiGraphics g, Font labelFont, int color) {
            int textY = AelisPlanLayout.centeredTextTop(getY(), getHeight(), labelFont.lineHeight);
            // 1.20.1's scrolling helper centers a nine-pixel line and then adds one pixel.
            // Pin that helper to our baseline while retaining native long-label scrolling.
            renderScrollingString(g, labelFont, getMessage(), getX() + 3, textY - 1,
                    getX() + getWidth() - 3, textY + 8, color);
        }
    }

    private final class GraphFullscreenButton extends PlanButton {
        private GraphFullscreenButton() {
            super(0, 0, 40, GRAPH_CONTROL_HEIGHT, tr("tree.fullscreen"), () -> setGraphFullscreen(!graphFullscreen));
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mx, int my, float partialTicks) {
            graphControl(g, font, getMessage(), getX(), getY(), getWidth(), isHoveredOrFocused());
        }
    }

    /** Keep the active filter visible using AE2's own highlight; rendering stays entirely native. */
    private static final class PlanFilterButton extends PlanButton {
        private boolean selected;

        private PlanFilterButton(int x, int y, int width, int height, Component label, Runnable action) {
            super(x, y, width, height, label, action);
        }

        @Override
        public boolean isHovered() {
            return selected || super.isHovered();
        }
    }
}
