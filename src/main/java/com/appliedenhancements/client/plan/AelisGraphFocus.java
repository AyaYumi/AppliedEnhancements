package com.appliedenhancements.client.plan;

import appeng.api.client.AEKeyRendering;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AmountFormat;
import com.appliedenhancements.client.CraftingPlanAmountFormatter;
import com.appliedenhancements.plan.AelisPlanGraph;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** Plan D: Three-column focus view (Used by <- Selected -> Direct inputs) with breadcrumb trail. */
final class AelisGraphFocus {
    private static final int SURFACE = 0xFFFCFAFE;
    private static final int CONTROL = 0xFFF2EDF8;
    private static final int DIVIDER = 0xFFE0D8EA;
    private static final int OUTLINE = 0xFFCFC4DB;
    private static final int CRUMB_HEIGHT = 18;
    private static final int COL_HEADER = 18;
    private static final int ITEM_HEIGHT = 22;
    private static final int ITEM_STEP = 25;
    private static final int MAX_CRUMBS = 16;

    static final class State {
        final List<Integer> trail = new ArrayList<>();
        int upstreamScroll;
        int downstreamScroll;

        void reset(int root) {
            trail.clear();
            if (root >= 0) trail.add(root);
            upstreamScroll = 0;
            downstreamScroll = 0;
        }

        void visit(int node) {
            if (node < 0) return;
            upstreamScroll = 0;
            downstreamScroll = 0;
            int existing = trail.lastIndexOf(node);
            if (existing >= 0) {
                while (trail.size() > existing + 1) trail.remove(trail.size() - 1);
                return;
            }
            trail.add(node);
            while (trail.size() > MAX_CRUMBS) trail.remove(0);
        }

        int jumpCrumb(int index) {
            if (index < 0 || index >= trail.size()) return -1;
            while (trail.size() > index + 1) trail.remove(trail.size() - 1);
            upstreamScroll = 0;
            downstreamScroll = 0;
            return trail.get(trail.size() - 1);
        }
    }

    record Area(int left, int top, int right, int bottom, int upstreamCount, int downstreamCount) {
        int colTop() { return top + CRUMB_HEIGHT + 4; }
        int colBottom() { return bottom; }
        int gap() { return 5; }
        int sideWidth() { return Math.max(76, (right - left - gap() * 2) * 30 / 100); }
        int leftColLeft() { return left; }
        int leftColRight() { return left + sideWidth(); }
        int rightColLeft() { return right - sideWidth(); }
        int rightColRight() { return right; }
        int centerLeft() { return leftColRight() + gap(); }
        int centerRight() { return rightColLeft() - gap(); }
        int listTop() { return colTop() + COL_HEADER + 3; }
        int listBottom() { return colBottom() - 3; }
        int locateBtnTop() { return colBottom() - 22; }
        int locateBtnBottom() { return colBottom() - 5; }

        int maxScroll(int count) {
            int content = count * ITEM_STEP;
            return Math.max(0, content - (listBottom() - listTop()));
        }

        int clampUpstream(int scroll) { return net.minecraft.util.Mth.clamp(scroll, 0, maxScroll(upstreamCount)); }
        int clampDownstream(int scroll) { return net.minecraft.util.Mth.clamp(scroll, 0, maxScroll(downstreamCount)); }

        boolean inUpstream(double x, double y) {
            return x >= leftColLeft() && x < leftColRight() && y >= colTop() && y < colBottom();
        }

        boolean inDownstream(double x, double y) {
            return x >= rightColLeft() && x < rightColRight() && y >= colTop() && y < colBottom();
        }

        boolean inLocateButton(double x, double y) {
            return x >= centerLeft() + 8 && x < centerRight() - 8
                    && y >= locateBtnTop() && y < locateBtnBottom();
        }

        int upstreamAt(double x, double y, int scroll) {
            return itemAt(x, y, leftColLeft() + 4, leftColRight() - 6, clampUpstream(scroll), upstreamCount);
        }

        int downstreamAt(double x, double y, int scroll) {
            return itemAt(x, y, rightColLeft() + 4, rightColRight() - 6, clampDownstream(scroll), downstreamCount);
        }

        private int itemAt(double x, double y, int x1, int x2, int scroll, int count) {
            if (x < x1 || x >= x2 || y < listTop() || y >= listBottom()) return -1;
            double rel = y - listTop() + scroll;
            int idx = (int) rel / ITEM_STEP;
            return idx >= 0 && idx < count && rel - idx * ITEM_STEP < ITEM_HEIGHT ? idx : -1;
        }
    }

    record CrumbHit(int trailIndex, int x1, int x2) {}

    private AelisGraphFocus() {}

    static List<CrumbHit> layoutCrumbs(Font font, Area a, State state, int root,
            Map<Integer, AelisPlanRows.Row<AEKey>> rows) {
        var hits = new ArrayList<CrumbHit>();
        int maxRight = a.right() - 6;
        // Start from the tail so recent items are always visible if trail is long.
        int start = 0;
        int totalWidth = 0;
        int avail = Math.max(40, maxRight - (a.left() + 6));
        int[] widths = new int[state.trail.size()];
        for (int i = 0; i < state.trail.size(); i++) {
            String label = crumbLabel(state.trail.get(i), root, rows);
            widths[i] = Math.min(84, font.width(label) + 10);
        }
        for (int i = state.trail.size() - 1; i >= 0; i--) {
            int needed = widths[i] + (i < state.trail.size() - 1 ? 10 : 0);
            if (totalWidth + needed > avail && i < state.trail.size() - 1) {
                start = i + 1;
                break;
            }
            totalWidth += needed;
        }
        int x = a.left() + 6;
        for (int i = start; i < state.trail.size(); i++) {
            int w = Math.min(widths[i], Math.max(24, maxRight - x));
            hits.add(new CrumbHit(i, x, x + w));
            x += w + 10;
            if (x >= maxRight) break;
        }
        return hits;
    }

    static int crumbAt(Font font, Area a, State state, int root, Map<Integer, AelisPlanRows.Row<AEKey>> rows,
            double x, double y) {
        if (y < a.top() + 2 || y >= a.top() + CRUMB_HEIGHT - 1) return -1;
        for (var hit : layoutCrumbs(font, a, state, root, rows)) {
            if (x >= hit.x1() && x < hit.x2()) return hit.trailIndex();
        }
        return -1;
    }

    static void draw(GuiGraphics g, Minecraft minecraft, Font font, Area a, State state, int leftPos, int topPos,
            int mx, int my, int selected, AelisPlanGraph graph, AelisGraphLayout.Drawing drawing,
            Map<Integer, AelisPlanRows.Row<AEKey>> rows, AelisGraphStyle.Card card,
            List<AelisPlanGraph.Edge> consumers, List<AelisPlanGraph.Edge> deps) {
        int localX = mx - leftPos;
        int localY = my - topPos;

        // 1. Breadcrumb bar.
        AelisGraphStyle.rounded(g, a.left(), a.top(), a.right(), a.top() + CRUMB_HEIGHT,
                AelisGraphStyle.PANEL, AelisGraphStyle.BORDER);
        var crumbs = layoutCrumbs(font, a, state, graph.root(), rows);
        int cy = a.top() + (CRUMB_HEIGHT - font.lineHeight) / 2;
        for (int i = 0; i < crumbs.size(); i++) {
            var c = crumbs.get(i);
            boolean last = i == crumbs.size() - 1;
            boolean hover = localY >= a.top() + 2 && localY < a.top() + CRUMB_HEIGHT - 1
                    && localX >= c.x1() && localX < c.x2();
            int fill = last ? 0xFFE9DDF6 : hover ? 0xFFECE4F5 : CONTROL;
            int border = last || hover ? AelisGraphStyle.VIOLET : OUTLINE;
            AelisGraphStyle.rounded(g, c.x1(), a.top() + 2, c.x2(), a.top() + CRUMB_HEIGHT - 2, fill, border);
            String label = crumbLabel(state.trail.get(c.trailIndex()), graph.root(), rows);
            AelisGraphStyle.clipped(g, font, label, c.x1() + 4, cy, c.x2() - c.x1() - 8,
                    last ? AelisGraphStyle.VIOLET : AelisGraphStyle.INK);
            if (!last) g.drawString(font, "›", c.x2() + 3, cy, AelisGraphStyle.MUTED, false);
        }

        // 2. Left column: Upstream consumers ("Used by").
        int hoveredUp = a.upstreamAt(localX, localY, state.upstreamScroll);
        drawSideColumn(g, minecraft, font, a.leftColLeft(), a.colTop(), a.leftColRight(), a.colBottom(),
                leftPos, topPos, a.clampUpstream(state.upstreamScroll), a.maxScroll(consumers.size()),
                AelisGraphStyle.label("focus.upstream", consumers.size()),
                AelisGraphStyle.label("focus.empty_upstream"), AelisGraphStyle.VIOLET,
                consumers, true, selected, drawing, rows, hoveredUp);

        // 3. Center column: Focused material details.
        drawCenterCard(g, minecraft, font, a, localX, localY, selected, graph, rows.get(selected), card);

        // 4. Right column: Downstream inputs ("Direct inputs").
        int hoveredDown = a.downstreamAt(localX, localY, state.downstreamScroll);
        drawSideColumn(g, minecraft, font, a.rightColLeft(), a.colTop(), a.rightColRight(), a.colBottom(),
                leftPos, topPos, a.clampDownstream(state.downstreamScroll), a.maxScroll(deps.size()),
                AelisGraphStyle.label("focus.downstream", deps.size()),
                AelisGraphStyle.label("focus.empty_downstream"), AelisGraphStyle.TEAL,
                deps, false, selected, drawing, rows, hoveredDown);
    }

    private static void drawSideColumn(GuiGraphics g, Minecraft minecraft, Font font,
            int x1, int y1, int x2, int y2, int leftPos, int topPos, int scroll, int maxScroll,
            Component title, Component emptyLabel, int accent, List<AelisPlanGraph.Edge> edges,
            boolean upstream, int selected, AelisGraphLayout.Drawing drawing,
            Map<Integer, AelisPlanRows.Row<AEKey>> rows, int hovered) {
        AelisGraphStyle.rounded(g, x1, y1, x2, y2, AelisGraphStyle.PANEL, AelisGraphStyle.BORDER);
        g.fill(x1 + 2, y1 + 1, x2 - 2, y1 + COL_HEADER, 0xFFEDE6F6);
        g.fill(x1 + 1, y1 + COL_HEADER - 1, x2 - 1, y1 + COL_HEADER, DIVIDER);
        g.fill(x1 + 2, y1 + 3, x1 + 4, y1 + COL_HEADER - 3, accent);
        AelisGraphStyle.clipped(g, font, title.getString(), x1 + 8, y1 + (COL_HEADER - font.lineHeight) / 2,
                x2 - x1 - 12, accent);

        int listTop = y1 + COL_HEADER + 3;
        int listBottom = y2 - 3;
        if (edges.isEmpty()) {
            AelisGraphStyle.clipped(g, font, emptyLabel.getString(), x1 + 6, listTop + 6,
                    x2 - x1 - 12, AelisGraphStyle.MUTED);
            return;
        }
        g.enableScissor(leftPos + x1 + 2, topPos + listTop, leftPos + x2 - 2, topPos + listBottom);
        int cardRight = x2 - (maxScroll > 0 ? 8 : 4);
        int first = Math.max(0, scroll / ITEM_STEP);
        for (int i = first; i < edges.size(); i++) {
            int y = listTop + i * ITEM_STEP - scroll;
            if (y >= listBottom) break;
            if (y + ITEM_HEIGHT <= listTop) continue;
            var edge = edges.get(i);
            int node = upstream ? edge.consumer() : edge.input();
            var row = rows.get(node);
            if (row == null) continue;
            boolean internal = !edge.alternative() && drawing != null
                    && drawing.groupOf()[node] == drawing.groupOf()[selected];
            boolean isMissing = row.missing().signum() > 0;
            boolean isHover = i == hovered;
            int fill = internal ? 0xFFF8E8F2 : isMissing ? 0xFFFFF4E6 : SURFACE;
            if (isHover) fill = internal ? 0xFFF3DAE9 : isMissing ? 0xFFFFE8CC : 0xFFEDE4F7;
            int ink = internal ? AelisGraphStyle.PINK : isMissing ? AelisGraphStyle.AMBER_BRIGHT : accent;
            AelisGraphStyle.rounded(g, x1 + 4, y, cardRight, y + ITEM_HEIGHT, fill, isHover ? ink : OUTLINE);
            AEKeyRendering.drawInGui(minecraft, g, x1 + 6, y + (ITEM_HEIGHT - 16) / 2, row.key());
            int ty = y + (ITEM_HEIGHT - font.lineHeight) / 2;
            String tag = internal ? "↻" : edge.alternative() ? "┄" : isMissing ? "!" : "";
            int tagW = tag.isEmpty() ? 0 : font.width(tag) + 4;
            AelisGraphStyle.clipped(g, font, row.name(), x1 + 24, ty,
                    Math.max(10, cardRight - x1 - 34 - tagW), AelisGraphStyle.INK);
            if (!tag.isEmpty()) g.drawString(font, tag, cardRight - 10 - tagW, ty, ink, false);
            g.drawString(font, upstream ? "‹" : "›", cardRight - 8, ty, ink, false);
        }
        g.disableScissor();

        if (maxScroll > 0) {
            int trackH = listBottom - listTop - 4;
            int thumb = Math.max(10, trackH * trackH / (trackH + maxScroll));
            int ty = listTop + 2 + (trackH - thumb) * scroll / maxScroll;
            g.fill(x2 - 5, listTop + 2, x2 - 3, listBottom - 2, DIVIDER);
            g.fill(x2 - 5, ty, x2 - 3, ty + thumb, 0xFFAD9BC4);
        }
    }

    private static void drawCenterCard(GuiGraphics g, Minecraft minecraft, Font font, Area a,
            int localX, int localY, int selected, AelisPlanGraph graph,
            AelisPlanRows.Row<AEKey> row, AelisGraphStyle.Card card) {
        int x1 = a.centerLeft(), y1 = a.colTop(), x2 = a.centerRight(), y2 = a.colBottom();
        AelisGraphStyle.rounded(g, x1, y1, x2, y2, SURFACE, AelisGraphStyle.VIOLET);
        if (row == null || card == null) return;

        int pad = 7;
        int ix = x1 + pad, end = x2 - pad;
        int y = y1 + pad;

        // Hero banner.
        int heroH = (y2 - y1) >= 180 ? 48 : 38;
        AelisGraphStyle.rounded(g, ix, y, end, y + heroH, card.fill(), OUTLINE);
        int tile = heroH >= 48 ? 26 : 22;
        int tileX = ix + 6, tileY = y + (heroH - tile - 4) / 2;
        AelisGraphStyle.rounded(g, tileX, tileY, tileX + tile, tileY + tile, SURFACE, DIVIDER);
        AEKeyRendering.drawInGui(minecraft, g, tileX + (tile - 16) / 2, tileY + (tile - 16) / 2, row.key());
        int tx = tileX + tile + 6, tw = end - tx - 5;
        AelisGraphStyle.clipped(g, font, row.name(), tx, y + 5, tw, AelisGraphStyle.INK);
        AelisGraphStyle.clipped(g, font, card.status().getString() + " " + card.amount(),
                tx, y + (heroH >= 48 ? 18 : 16), tw, card.ink());
        if (heroH >= 48) {
            AelisGraphStyle.clipped(g, font, row.key().getId().toString(), tx, y + 30, tw, AelisGraphStyle.MUTED);
        }
        AelisGraphStyle.supplyBar(g, ix + 6, y + heroH - 5, end - ix - 12, card, false);

        y += heroH + 6;
        // Quantity stats box (fits dynamically into remaining height).
        int stats = row.cyclic().signum() > 0 ? 5 : 4;
        int availH = a.locateBtnTop() - 5 - y;
        int step = net.minecraft.util.Mth.clamp(availH / Math.max(1, stats), 13, 19);
        int statEnd = Math.min(a.locateBtnTop() - 5, y + stats * step + 4);
        if (statEnd - y >= 24) {
            AelisGraphStyle.rounded(g, ix, y, end, statEnd, AelisGraphStyle.PANEL, OUTLINE);
            drawStat(g, font, row.key(), "demand", row.demand(), ix, end, y + 2, step, AelisGraphStyle.INK, statEnd);
            drawStat(g, font, row.key(), "craft", row.craft(), ix, end, y + 2 + step, step, AelisGraphStyle.BLUE, statEnd);
            drawStat(g, font, row.key(), "stored", row.stored(), ix, end, y + 2 + 2 * step, step, AelisGraphStyle.GREEN, statEnd);
            drawStat(g, font, row.key(), "missing", row.missing(), ix, end, y + 2 + 3 * step, step, AelisGraphStyle.AMBER_BRIGHT, statEnd);
            if (stats == 5) {
                drawStat(g, font, row.key(), "cyclic", row.cyclic(), ix, end, y + 2 + 4 * step, step, AelisGraphStyle.PINK, statEnd);
            }
        }

        // Bottom "Locate in Graph" button.
        boolean btnHover = a.inLocateButton(localX, localY);
        AelisGraphStyle.rounded(g, x1 + 8, a.locateBtnTop(), x2 - 8, a.locateBtnBottom(),
                btnHover ? 0xFFE6D8F6 : CONTROL, btnHover ? AelisGraphStyle.VIOLET : OUTLINE);
        var label = AelisGraphStyle.label("locate_in_graph").getString();
        int lw = Math.min(x2 - x1 - 24, font.width(label));
        AelisGraphStyle.clipped(g, font, label, (x1 + x2 - lw) / 2,
                a.locateBtnTop() + (a.locateBtnBottom() - a.locateBtnTop() - font.lineHeight) / 2,
                x2 - x1 - 24, AelisGraphStyle.VIOLET);
    }

    private static void drawStat(GuiGraphics g, Font font, AEKey key, String name, BigInteger value,
            int x1, int x2, int y, int step, int color, int maxBottom) {
        if (y + font.lineHeight > maxBottom) return;
        int left = x1 + 7, right = x2 - 7;
        int maxAmt = Math.max(20, (right - left) / 2);
        String amt = CraftingPlanAmountFormatter.format(key, value, AmountFormat.SLOT);
        int w = Math.min(maxAmt, font.width(amt));
        int by = y + (step - font.lineHeight) / 2;
        AelisGraphStyle.clipped(g, font, AelisGraphStyle.label("stat." + name).getString(),
                left, by, Math.max(10, right - left - w - 4), AelisGraphStyle.MUTED);
        AelisGraphStyle.clipped(g, font, amt, right - w, by, w,
                value.signum() == 0 ? AelisGraphStyle.MUTED : color);
    }

    private static String crumbLabel(int node, int root, Map<Integer, AelisPlanRows.Row<AEKey>> rows) {
        if (node == root) return AelisGraphStyle.label("focus.back_root").getString();
        var row = rows.get(node);
        return row == null ? "#" + node : row.name();
    }
}
