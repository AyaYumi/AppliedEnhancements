package com.appliedenhancements.client.plan;

import appeng.api.client.AEKeyRendering;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AmountFormat;
import com.appliedenhancements.client.CraftingPlanAmountFormatter;
import com.appliedenhancements.plan.AelisPlanGraph;
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/** Plan C: Collapsible hierarchical tree-table with cycle protection and shared-node references. */
final class AelisGraphOutline {
    static final int HEADER_HEIGHT = 16;
    static final int ROW_HEIGHT = 21;
    private static final int SURFACE = 0xFFFCFAFE;
    private static final int ALT_ROW = 0xFFF5F1FA;
    private static final int SELECTED_BG = 0xFFE9DFF6;
    private static final int HOVER_BG = 0xFFEEE8F7;
    private static final int MISSING_BG = 0xFFFFF3E4;
    private static final int MISSING_HOVER = 0xFFFFE9CF;
    private static final int DIVIDER = 0xFFE0D8EA;

    record Entry(int node, int depth, boolean hasChildren, boolean expanded,
            boolean sharedRef, boolean cyclicRef, boolean alternative, int firstRowIndex) {}

    record Area(int left, int top, int right, int bottom, int entryCount) {
        int listTop() { return top + HEADER_HEIGHT; }
        int listBottom() { return bottom - 2; }
        int visibleRows() { return Math.max(1, (listBottom() - listTop()) / ROW_HEIGHT); }
        int maxScroll() { return Math.max(0, entryCount - visibleRows()); }
        int scroll(int scroll) { return net.minecraft.util.Mth.clamp(scroll, 0, maxScroll()); }
        int rowAt(double x, double y, int scroll) {
            if (x < left + 2 || x >= right - 8 || y < listTop() || y >= listBottom()) return -1;
            int idx = scroll(scroll) + (int) ((y - listTop()) / ROW_HEIGHT);
            return idx >= 0 && idx < entryCount ? idx : -1;
        }
        boolean chevronAt(double x, Entry entry) {
            if (!entry.hasChildren()) return false;
            int indent = Math.min(entry.depth(), 10) * 10;
            int cx = left + 6 + indent;
            return x >= cx - 2 && x < cx + 12;
        }
    }

    private AelisGraphOutline() {}

    /** Default expansion: expand root and ancestors of missing nodes (bounded for huge graphs). */
    static Set<Integer> defaultExpanded(AelisPlanGraph graph, Map<Integer, AelisPlanRows.Row<AEKey>> rows) {
        var expanded = new HashSet<Integer>();
        if (graph == null || graph.keys().isEmpty()) return expanded;
        int root = graph.root();
        expanded.add(root);
        // Build reverse edges to expand paths to missing nodes (up to 64 expanded nodes).
        int n = graph.keys().size();
        var consumers = new ArrayList<List<Integer>>(n);
        for (int i = 0; i < n; i++) consumers.add(new ArrayList<>());
        for (var e : graph.edges()) consumers.get(e.input()).add(e.consumer());
        var queue = new ArrayDeque<Integer>();
        for (int i = 0; i < n; i++) {
            var r = rows.get(i);
            if (r != null && r.missing().signum() > 0) queue.add(i);
        }
        var seen = new BitSet(n);
        while (!queue.isEmpty() && expanded.size() < 64) {
            int cur = queue.remove();
            for (int parent : consumers.get(cur)) {
                if (!seen.get(parent)) {
                    seen.set(parent);
                    expanded.add(parent);
                    if (expanded.size() < 64) queue.add(parent);
                }
            }
        }
        // If no missing nodes were expanded beyond root, expand immediate children of root when small.
        if (expanded.size() == 1 && n <= 128) {
            for (var e : graph.edges()) {
                if (e.consumer() == root && expanded.size() < 24) expanded.add(e.input());
            }
        }
        return expanded;
    }

    /** Ensure a shortest path from root to {@code target} is expanded in the outline. */
    static void expandPathTo(AelisPlanGraph graph, int target, Set<Integer> expanded) {
        if (graph == null || target < 0 || target >= graph.keys().size()) return;
        int n = graph.keys().size();
        int root = graph.root();
        if (target == root) return;
        var children = new ArrayList<List<Integer>>(n);
        for (int i = 0; i < n; i++) children.add(new ArrayList<>());
        for (var e : graph.edges()) children.get(e.consumer()).add(e.input());
        int[] parent = new int[n];
        Arrays.fill(parent, -1);
        var queue = new ArrayDeque<Integer>();
        parent[root] = root;
        queue.add(root);
        while (!queue.isEmpty()) {
            int cur = queue.remove();
            if (cur == target) break;
            for (int next : children.get(cur)) {
                if (parent[next] < 0) {
                    parent[next] = cur;
                    queue.add(next);
                }
            }
        }
        if (parent[target] < 0) return;
        int cur = parent[target];
        while (cur != root && cur >= 0) {
            expanded.add(cur);
            cur = parent[cur];
        }
        expanded.add(root);
    }

    /** Iterative, cycle-safe DFS flattening of the dependency DAG into outline rows. */
    static List<Entry> buildEntries(AelisPlanGraph graph, Set<Integer> expandedNodes, Set<Integer> matches,
            Set<Integer> hiddenSatisfied, Map<Integer, AelisPlanRows.Row<AEKey>> rows) {
        if (graph == null || graph.keys().isEmpty()) return List.of();
        int n = graph.keys().size();
        int root = graph.root();

        // Build adjacency + optional filter/visibility mask.
        var children = new ArrayList<List<AelisPlanGraph.Edge>>(n);
        var parents = new ArrayList<List<Integer>>(n);
        for (int i = 0; i < n; i++) {
            children.add(new ArrayList<>());
            parents.add(new ArrayList<>());
        }
        for (var e : graph.edges()) {
            if (e.consumer() != e.input()) {
                children.get(e.consumer()).add(e);
                parents.get(e.input()).add(e.consumer());
            }
        }

        // Compute allowed nodes from filter matches (ancestors + descendants of matches).
        BitSet allowed = new BitSet(n);
        if (matches == null) {
            allowed.set(0, n);
        } else {
            var q = new ArrayDeque<Integer>();
            for (int m : matches) {
                if (m >= 0 && m < n && !allowed.get(m)) { allowed.set(m); q.add(m); }
            }
            while (!q.isEmpty()) {
                int cur = q.remove();
                for (var e : children.get(cur)) {
                    if (!allowed.get(e.input())) { allowed.set(e.input()); q.add(e.input()); }
                }
            }
            for (int i = allowed.nextSetBit(0); i >= 0; i = allowed.nextSetBit(i + 1)) q.add(i);
            while (!q.isEmpty()) {
                int cur = q.remove();
                for (int p : parents.get(cur)) {
                    if (!allowed.get(p)) { allowed.set(p); q.add(p); }
                }
            }
        }

        // Prune pure satisfied-from-stock leaves bottom-up when requested.
        if (hiddenSatisfied != null && !hiddenSatisfied.isEmpty()) {
            var remaining = new int[n];
            var q = new ArrayDeque<Integer>();
            for (int i = allowed.nextSetBit(0); i >= 0; i = allowed.nextSetBit(i + 1)) {
                int cnt = 0;
                for (var e : children.get(i)) if (allowed.get(e.input())) cnt++;
                remaining[i] = cnt;
                boolean keep = i == root || (matches != null && matches.contains(i));
                if (!keep && cnt == 0 && hiddenSatisfied.contains(i)) q.add(i);
            }
            while (!q.isEmpty()) {
                int cur = q.remove();
                if (!allowed.get(cur)) continue;
                allowed.clear(cur);
                for (int p : parents.get(cur)) {
                    if (!allowed.get(p)) continue;
                    remaining[p]--;
                    boolean keep = p == root || (matches != null && matches.contains(p));
                    if (!keep && remaining[p] == 0 && hiddenSatisfied.contains(p)) q.add(p);
                }
            }
        }
        if (!allowed.get(root)) return List.of();

        // Sort each node's children: missing first, then crafted, then cyclic, then stored, then id.
        Comparator<AelisPlanGraph.Edge> childOrder = Comparator
                .<AelisPlanGraph.Edge>comparingInt(e -> priority(rows == null ? null : rows.get(e.input())))
                .thenComparing(AelisPlanGraph.Edge::alternative)
                .thenComparingInt(AelisPlanGraph.Edge::input);

        var entries = new ArrayList<Entry>();
        var firstRow = new HashMap<Integer, Integer>();
        var onPath = new BitSet(n);

        // Stack items: positive = enter node, negative (~node) = exit node from active path.
        record Frame(int node, int depth, boolean alternative, boolean exit) {}
        var stack = new ArrayDeque<Frame>();
        stack.push(new Frame(root, 0, false, false));

        while (!stack.isEmpty() && entries.size() < AelisPlanGraph.MAX_NODES * 2) {
            var frame = stack.pop();
            if (frame.exit()) {
                onPath.clear(frame.node());
                continue;
            }
            int node = frame.node();
            Integer first = firstRow.get(node);
            if (first != null) {
                entries.add(new Entry(node, frame.depth(), false, false, true,
                        onPath.get(node), frame.alternative(), first));
                continue;
            }
            var kids = new ArrayList<AelisPlanGraph.Edge>();
            var seenKid = new HashSet<Integer>();
            for (var e : children.get(node)) {
                if (allowed.get(e.input()) && seenKid.add(e.input())) kids.add(e);
            }
            boolean hasChildren = !kids.isEmpty();
            boolean expanded = hasChildren && expandedNodes.contains(node);
            int rowIndex = entries.size();
            firstRow.put(node, rowIndex);
            entries.add(new Entry(node, frame.depth(), hasChildren, expanded, false,
                    false, frame.alternative(), rowIndex));

            if (expanded) {
                kids.sort(childOrder);
                onPath.set(node);
                stack.push(new Frame(node, frame.depth(), false, true));
                for (int i = kids.size() - 1; i >= 0; i--) {
                    var kid = kids.get(i);
                    stack.push(new Frame(kid.input(), frame.depth() + 1, kid.alternative(), false));
                }
            }
        }
        return List.copyOf(entries);
    }

    private static int priority(AelisPlanRows.Row<AEKey> row) {
        if (row == null) return 4;
        if (row.missing().signum() > 0) return 0;
        if (row.cyclic().signum() > 0) return 1;
        if (row.craft().signum() > 0) return 2;
        if (row.stored().signum() > 0) return 3;
        return 4;
    }

    static void draw(GuiGraphics g, Minecraft minecraft, Font font, Area a, int scroll, int hoveredRow,
            int selectedNode, Set<Integer> matches, List<Entry> entries,
            Map<Integer, AelisPlanRows.Row<AEKey>> rows) {
        AelisGraphStyle.rounded(g, a.left(), a.top(), a.right(), a.bottom(), AelisGraphStyle.PANEL, AelisGraphStyle.BORDER);
        int width = a.right() - a.left();
        boolean showAllCols = width >= 300;
        boolean showStoredCol = width >= 250;
        int colRight = a.right() - 10;
        int colW = showAllCols ? 48 : 44;
        int missingRight = colRight;
        int craftRight = missingRight - colW;
        int storedRight = showStoredCol ? craftRight - colW : craftRight;
        int demandRight = showAllCols ? storedRight - colW : storedRight;
        int nameRight = (showAllCols ? demandRight : showStoredCol ? storedRight : craftRight) - colW - 6;

        // Header bar.
        g.fill(a.left() + 2, a.top() + 1, a.right() - 2, a.listTop(), 0xFFE9E2F3);
        g.fill(a.left() + 1, a.listTop() - 1, a.right() - 1, a.listTop(), DIVIDER);
        int hy = a.top() + (HEADER_HEIGHT - font.lineHeight) / 2;
        g.drawString(font, tr("material"), a.left() + 8, hy, AelisGraphStyle.INK, false);
        if (showAllCols) right(g, font, tr("demand"), demandRight, hy, AelisGraphStyle.MUTED);
        if (showStoredCol) right(g, font, tr("stored"), storedRight, hy, AelisGraphStyle.GREEN);
        right(g, font, tr("craft"), craftRight, hy, AelisGraphStyle.BLUE);
        right(g, font, AelisGraphStyle.label("stat.missing"), missingRight, hy, AelisGraphStyle.AMBER);

        if (entries.isEmpty()) {
            AelisGraphStyle.clipped(g, font, tr("empty").getString(), a.left() + 10, a.listTop() + 8,
                    width - 20, AelisGraphStyle.MUTED);
            return;
        }

        int offset = a.scroll(scroll);
        int visible = a.visibleRows();
        for (int i = 0; i < visible && offset + i < entries.size(); i++) {
            int idx = offset + i;
            var entry = entries.get(idx);
            var row = rows.get(entry.node());
            if (row == null) continue;
            int y = a.listTop() + i * ROW_HEIGHT;
            boolean isSelected = entry.node() == selectedNode && !entry.sharedRef();
            boolean isMatch = matches.contains(entry.node());
            boolean isHover = idx == hoveredRow;
            boolean isMissing = row.missing().signum() > 0;

            int bg = isSelected ? SELECTED_BG
                    : isMissing ? (isHover ? MISSING_HOVER : MISSING_BG)
                    : isHover ? HOVER_BG
                    : i % 2 == 0 ? SURFACE : ALT_ROW;
            g.fill(a.left() + 2, y, a.right() - 8, y + ROW_HEIGHT, bg);
            g.fill(a.left() + 2, y + ROW_HEIGHT - 1, a.right() - 8, y + ROW_HEIGHT, 0xFFECE6F4);

            // Left status stripe.
            if (isSelected) g.fill(a.left() + 2, y + 1, a.left() + 4, y + ROW_HEIGHT - 1, AelisGraphStyle.VIOLET);
            else if (isMissing) g.fill(a.left() + 2, y + 1, a.left() + 4, y + ROW_HEIGHT - 1, AelisGraphStyle.AMBER_BRIGHT);
            else if (row.cyclic().signum() > 0) g.fill(a.left() + 2, y + 1, a.left() + 4, y + ROW_HEIGHT - 1, AelisGraphStyle.PINK);
            else if (isMatch) g.fill(a.left() + 2, y + 1, a.left() + 4, y + ROW_HEIGHT - 1, AelisGraphStyle.VIOLET);

            int clampedDepth = Math.min(entry.depth(), 10);
            int indent = clampedDepth * 10;
            // Subtle tree branch connectors.
            for (int d = 1; d <= clampedDepth; d++) {
                int gx = a.left() + 9 + (d - 1) * 10;
                g.fill(gx, y, gx + 1, y + ROW_HEIGHT, 0xFFD9CFE7);
            }
            if (clampedDepth > 0) {
                int gx = a.left() + 9 + (clampedDepth - 1) * 10;
                g.fill(gx, y + ROW_HEIGHT / 2, gx + 6, y + ROW_HEIGHT / 2 + 1, 0xFFB8ABC9);
            }

            int x = a.left() + 6 + indent;
            int textY = y + (ROW_HEIGHT - font.lineHeight) / 2;
            if (entry.hasChildren()) {
                g.drawString(font, entry.expanded() ? "▾" : "▸", x + 1, textY, AelisGraphStyle.VIOLET, false);
            } else if (entry.sharedRef()) {
                g.drawString(font, entry.cyclicRef() ? "↻" : "↗", x, textY,
                        entry.cyclicRef() ? AelisGraphStyle.PINK : AelisGraphStyle.MUTED, false);
            }
            x += 10;
            AEKeyRendering.drawInGui(minecraft, g, x, y + (ROW_HEIGHT - 16) / 2, row.key());
            x += 19;

            String badge = entry.depth() > 10 ? "L" + entry.depth() + " " : "";
            String suffix = entry.alternative() ? " ┄" : "";
            int nameColor = entry.sharedRef() ? AelisGraphStyle.MUTED : AelisGraphStyle.INK;
            AelisGraphStyle.clipped(g, font, badge + row.name() + suffix, x, textY,
                    Math.max(16, nameRight - x), nameColor);

            if (showAllCols) amount(g, font, row.key(), row.demand(), demandRight, textY, AelisGraphStyle.INK);
            if (showStoredCol) amount(g, font, row.key(), row.stored(), storedRight, textY,
                    row.stored().signum() > 0 ? AelisGraphStyle.GREEN : AelisGraphStyle.MUTED);
            amount(g, font, row.key(), row.craft(), craftRight, textY,
                    row.craft().signum() > 0 ? AelisGraphStyle.BLUE : AelisGraphStyle.MUTED);
            amount(g, font, row.key(), row.missing(), missingRight, textY,
                    row.missing().signum() > 0 ? AelisGraphStyle.AMBER_BRIGHT : AelisGraphStyle.MUTED);
        }

        // Scrollbar.
        if (a.maxScroll() > 0) {
            int trackTop = a.listTop() + 2;
            int trackH = a.listBottom() - trackTop - 2;
            int thumb = Math.max(12, trackH * visible / Math.max(1, entries.size()));
            int ty = trackTop + (trackH - thumb) * offset / a.maxScroll();
            g.fill(a.right() - 6, trackTop, a.right() - 3, a.listBottom() - 2, DIVIDER);
            g.fill(a.right() - 6, ty, a.right() - 3, ty + thumb, 0xFFAD9BC4);
        }
    }

    private static void amount(GuiGraphics g, Font font, AEKey key, BigInteger value, int right, int y, int color) {
        String text = value.signum() == 0 ? "·" : CraftingPlanAmountFormatter.format(key, value, AmountFormat.SLOT);
        int w = Math.min(44, font.width(text));
        AelisGraphStyle.clipped(g, font, text, right - w, y, w, color);
    }

    private static void right(GuiGraphics g, Font font, net.minecraft.network.chat.Component label,
            int end, int y, int color) {
        g.drawString(font, label, end - font.width(label), y, color, false);
    }

    private static net.minecraft.network.chat.Component tr(String key) {
        return net.minecraft.network.chat.Component.translatable("gui.appliedenhancements.plan." + key);
    }
}
