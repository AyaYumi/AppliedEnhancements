package com.appliedenhancements.client.plan;

import appeng.api.client.AEKeyRendering;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AmountFormat;
import com.appliedenhancements.client.CraftingPlanAmountFormatter;
import com.appliedenhancements.plan.AelisPlanGraph;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** Light palette and native GUI rendering for the AELIS dependency canvas. */
final class AelisGraphStyle {
    static final int INK = 0xFF302B43;
    static final int MUTED = 0xFF625E77;
    static final int PANEL = 0xFFF5F2FA;
    static final int BORDER = 0xFFB9B1CB;
    static final int VIOLET = 0xFF69509B;
    static final int PINK = 0xFF923E72;
    static final int AMBER = 0xFF895011;
    static final int BLUE = 0xFF3F5F9B;
    static final int GREEN = 0xFF356C54;
    private static final int CYCLE_BORDER = 0xFFC084A9;

    record Card(List<FormattedCharSequence> name, Component status, String amount, int ink, int fill,
            AelisGraphLayout.NodeSize size) {}

    private AelisGraphStyle() {}

    static Component label(String id, Object... args) {
        return Component.translatable("gui.appliedenhancements.plan.tree." + id, args);
    }

    static Card card(Font font, AelisPlanRows.Row<AEKey> row, boolean target) {
        var amount = row.demand();
        String state = "node_input";
        int ink = MUTED, fill = 0xFFFAF8FC;
        if (row.missing().signum() > 0) {
            amount = row.missing(); state = "node_missing"; ink = AMBER; fill = 0xFFFFF3E0;
        } else if (target) {
            state = "node_target"; ink = VIOLET; fill = 0xFFF2E9FF;
        } else if (row.cyclic().signum() > 0) {
            amount = row.cyclic(); state = "node_cyclic"; ink = PINK; fill = 0xFFFFECF7;
        } else if (row.craft().signum() > 0) {
            amount = row.craft(); state = "node_craft"; ink = BLUE; fill = 0xFFEDF3FF;
        } else if (row.stored().signum() > 0) {
            amount = row.stored(); state = "node_stored"; ink = GREEN; fill = 0xFFECF7EF;
        }
        var status = label(state);
        String count = amount.signum() == 0 ? "" : "×" + CraftingPlanAmountFormatter.format(row.key(), amount, AmountFormat.SLOT);
        int width = Math.max(96, Math.max(35 + Math.min(126, font.width(row.name())),
                22 + font.width(status) + font.width(count)));
        var name = font.split(Component.literal(row.name()), width - 35);
        int height = 23 + Math.max(22, name.size() * (font.lineHeight + 1));
        return new Card(name, status, count, ink, fill, new AelisGraphLayout.NodeSize(width, height));
    }

    @SuppressWarnings("deprecation")
    static void canvas(GuiGraphics g, int left, int top, int right, int bottom) {
        if (right <= left || bottom <= top) return;
        g.drawManaged(() -> {
            rounded(g, left, top, right, bottom, 0xFFF4F0F9, BORDER);
            if (right - left < 6 || bottom - top < 6) return;
            g.fillGradient(left + 2, top + 2, right - 2, bottom - 2, 0xFFF1EAF8, 0xFFFAF8FC);
            for (int y = top + 7; y < bottom - 3; y += 9) {
                for (int x = left + 7; x < right - 3; x += 9) {
                    g.fill(x, y, x + 1, y + 1, 0xFFCFC3E0);
                }
            }
        });
    }

    static void rounded(GuiGraphics g, int x, int y, int right, int bottom, int fill, int border) {
        if (right - x < 5 || bottom - y < 5) return;
        g.fill(x + 2, y, right - 2, bottom, border);
        g.fill(x + 1, y + 1, right - 1, bottom - 1, border);
        g.fill(x, y + 2, right, bottom - 2, border);
        g.fill(x + 2, y + 1, right - 2, bottom - 1, fill);
        g.fill(x + 1, y + 2, right - 1, bottom - 2, fill);
    }

    static void panelIcon(GuiGraphics g, int x, int y, int color) {
        rounded(g, x, y, x + 13, y + 10, 0xFFF0E9F7, color);
        g.fill(x + 7, y + 1, x + 8, y + 9, color);
        g.fill(x + 9, y + 3, x + 11, y + 4, color);
        g.fill(x + 9, y + 6, x + 11, y + 7, color);
    }

    @SuppressWarnings("deprecation")
    static void draw(GuiGraphics g, Minecraft minecraft, Font font, AelisPlanGraph graph,
            AelisGraphLayout.Drawing drawing, AelisGraphInteraction interaction,
            Map<Integer, Card> cards, int selected, boolean highlighting, boolean layerGuides,
            AelisGraphInteraction.Bounds viewport) {
        var boxes = interaction.boxes(drawing);
        var endpoints = new HashMap<Integer, AelisGraphInteraction.Bounds>();
        var folded = new HashMap<Integer, Integer>();
        var cycles = new HashMap<Integer, AelisGraphInteraction.Bounds>();
        for (var box : boxes) endpoints.put(box.node(), new AelisGraphInteraction.Bounds(
                box.x(), box.y(), box.width(), box.height()));
        g.drawManaged(() -> {
            var wires = new Wires(g, viewport);
            if (layerGuides) guides(g, font, drawing.groups(), wires);
            for (var group : drawing.groups()) {
                if (!group.cyclic()) continue;
                var bounds = interaction.groupBounds(group, boxes);
                cycles.put(drawing.groupOf()[group.id()], bounds);
                if (group.collapsed()) {
                    for (int member : group.nodes()) {
                        endpoints.put(member, bounds);
                        folded.put(member, group.id());
                    }
                }
                if (intersects(bounds, viewport)) group(g, font, group, bounds);
            }
            var drawn = new HashSet<AelisPlanGraph.Edge>();
            for (var edge : graph.edges()) {
                int from = edge.consumer(), to = edge.input();
                var a = endpoints.get(from);
                var b = endpoints.get(to);
                if (a == null || b == null || a == b && folded.containsKey(from)) continue;
                var visibleEdge = new AelisPlanGraph.Edge(folded.getOrDefault(from, from),
                        folded.getOrDefault(to, to), edge.alternative());
                if (!drawn.add(visibleEdge)) continue;
                int fromGroup = drawing.groupOf()[from], toGroup = drawing.groupOf()[to];
                boolean internal = fromGroup == toGroup && !edge.alternative();
                int color = internal ? PINK : edge.alternative() ? 0xFF80758F
                        : cards.get(to).ink() == AMBER ? AMBER
                        : from == selected || to == selected ? VIOLET : 0xFF817D99;
                if (internal || from == to) {
                    wires.loop(a, b, cycles.get(fromGroup), color, edge.alternative());
                } else {
                    var cycle = cycles.get(toGroup);
                    // Enter at the group border rather than crossing the title bar to reach the member.
                    if (cycle != null && fromGroup != toGroup && a.y() + a.height() <= cycle.y()) {
                        b = new AelisGraphInteraction.Bounds(b.x(), cycle.y(), b.width(), b.height());
                    }
                    wires.link(a, b, color, edge.alternative());
                }
            }
        });
        for (var box : boxes) {
            var bounds = endpoints.get(box.node());
            if (!intersects(bounds, viewport)) continue;
            var card = cards.get(box.node());
            if (card != null) drawCard(g, minecraft, font, graph.keys().get(box.node()), box, card,
                    selected == box.node(), highlighting && drawing.matches().contains(box.node()));
        }
    }

    private static void guides(GuiGraphics g, Font font, List<AelisGraphLayout.Group> groups, Wires wires) {
        var view = wires.viewport();
        int left = (int) Math.ceil(view.x()) + 13;
        int right = (int) Math.floor(view.x() + view.width()) - 12;
        double y = Double.NEGATIVE_INFINITY;
        int layer = 0;
        for (var group : groups) {
            if (group.y() == y) continue;
            boolean first = !Double.isFinite(y);
            y = group.y();
            if (y + 24 >= view.y() && y <= view.y() + view.height()) {
                int yy = (int) y;
                if (!first) wires.stroke(left, yy - 19, right, yy - 19, 0xFFCFC2E0, true);
                g.fill(left, yy + 5, left + 1, yy + 18, first ? VIOLET : 0xFFB6A7CD);
                g.drawString(font, "L" + (layer < 10 ? "0" : "") + layer, left + 5, yy + 7,
                        first ? VIOLET : MUTED, false);
            }
            layer++;
        }
    }

    private static boolean intersects(AelisGraphInteraction.Bounds a, AelisGraphInteraction.Bounds b) {
        return a.x() < b.x() + b.width() && a.x() + a.width() > b.x()
                && a.y() < b.y() + b.height() && a.y() + a.height() > b.y();
    }

    private static void group(GuiGraphics g, Font font, AelisGraphLayout.Group group, AelisGraphInteraction.Bounds bounds) {
        int x = (int) Math.floor(bounds.x()), y = (int) Math.floor(bounds.y());
        int right = (int) Math.ceil(bounds.x() + bounds.width());
        int bottom = (int) Math.ceil(bounds.y() + bounds.height());
        rounded(g, x + 1, y + 2, right + 1, bottom + 3, 0x20744872, 0x20744872);
        rounded(g, x, y, right, bottom, 0xFFFFEDF7, CYCLE_BORDER);
        g.fill(x + 2, y + 1, right - 2, group.collapsed() ? bottom - 1 : y + 16, 0xFFF2D7E9);
        if (!group.collapsed()) g.fill(x + 1, y + 16, right - 1, y + 17, 0xFFDAB3CC);
        g.drawString(font, "↻", x + 5, y + 5, PINK, false);
        clipped(g, font, label(group.collapsed() ? "cycle_folded" : "cycle", group.nodes().size()).getString(),
                x + 17, y + 5, right - x - 32, PINK);
        g.drawString(font, group.collapsed() ? "+" : "−", right - 11, y + 5, PINK, false);
    }

    private static void drawCard(GuiGraphics g, Minecraft minecraft, Font font, AEKey key,
            AelisGraphLayout.Box box, Card card, boolean selected, boolean match) {
        int x = (int) Math.floor(box.x()), y = (int) Math.floor(box.y());
        int right = x + box.width(), bottom = y + box.height();
        rounded(g, x + 1, y + 2, right + 2, bottom + 3, 0xFFDED4EC, 0xFFDED4EC);
        if (selected || match) rounded(g, x - 1, y - 1, right + 1, bottom + 1, 0xFFEBE1F1, 0xFFEBE1F1);
        rounded(g, x, y, right, bottom, card.fill(), selected || match ? card.ink() : BORDER);
        rounded(g, x + 7, y + 5, x + 29, y + 27, 0xFFFCFAFE, 0xFFDAD1E6);
        AEKeyRendering.drawInGui(minecraft, g, x + 10, y + 8, key);
        for (int i = 0; i < card.name().size(); i++) {
            g.drawString(font, card.name().get(i), x + 33, y + 8 + i * (font.lineHeight + 1), INK, false);
        }
        g.fill(x + 7, bottom - 16, right - 6, bottom - 15, 0xFFDAD1E6);
        g.fill(x + 8, bottom - 10, x + 11, bottom - 7, card.ink());
        g.drawString(font, card.status(), x + 14, bottom - 12, card.ink(), false);
        g.drawString(font, card.amount(), right - 6 - font.width(card.amount()), bottom - 12, card.ink(), false);
    }

    static void clipped(GuiGraphics g, Font font, String value, int x, int y, int width, int color) {
        if (width <= 0) return;
        if (font.width(value) > width) value = font.plainSubstrByWidth(value, Math.max(0, width - font.width("…"))) + "…";
        g.drawString(font, value, x, y, color, false);
    }

    private record Wires(GuiGraphics g, AelisGraphInteraction.Bounds viewport) {
        void link(AelisGraphInteraction.Bounds a, AelisGraphInteraction.Bounds b, int color, boolean dashed) {
            int x1 = pixel(a.x() + a.width() / 2), x2 = pixel(b.x() + b.width() / 2);
            int dir = b.y() >= a.y() ? 1 : -1;
            int y1 = pixel(a.y() + (dir > 0 ? a.height() : 0));
            int y2 = pixel(b.y() + (dir > 0 ? -2 : b.height() + 1));
            int mid = (y1 + y2) / 2;
            stroke(x1, y1, x1, mid, color, dashed);
            stroke(x1, mid, x2, mid, color, dashed);
            stroke(x2, mid, x2, y2, color, dashed);
            arrow(x2, y2, 0, dir, color);
        }

        void loop(AelisGraphInteraction.Bounds a, AelisGraphInteraction.Bounds b,
                AelisGraphInteraction.Bounds cycle, int color, boolean dashed) {
            int dir = a.x() < b.x() ? 1 : -1;
            int from = pixel(a.x() + (dir > 0 ? a.width() : 0));
            int to = pixel(b.x() + (dir > 0 ? -4 : b.width() + 4));
            if (a != b && (to - from) * dir >= 12) {
                double port = dir > 0 ? 1.0 / 3 : 2.0 / 3;
                int y1 = pixel(a.y() + a.height() * port);
                int y2 = pixel(b.y() + b.height() * port);
                int mid = (from + to) / 2 - dir * 2;
                stroke(from, y1, mid, y1, color, dashed);
                stroke(mid, y1, mid, y2, color, dashed);
                stroke(mid, y2, to, y2, color, dashed);
                arrow(to, y2, dir, 0, color);
                return;
            }
            boolean right = b.y() >= a.y();
            int x1 = pixel(a.x() + (right ? a.width() : -1));
            int x2 = pixel(b.x() + (right ? b.width() + 4 : -4));
            int rail = cycle == null ? (right ? Math.max(x1, x2) + 15 : Math.min(x1, x2) - 15)
                    : pixel(right ? cycle.x() + cycle.width() - 6 : cycle.x() + 6);
            int y1 = pixel(a.y() + Math.min(a.height() / 2, 15));
            int y2 = pixel(b.y() + Math.min(b.height() - 4, 30));
            stroke(x1, y1, rail, y1, color, dashed);
            stroke(rail, y1, rail, y2, color, dashed);
            stroke(rail, y2, x2, y2, color, dashed);
            arrow(x2, y2, right ? -1 : 1, 0, color);
        }

        void arrow(int x, int y, int dx, int dy, int color) {
            for (int i = 0; i <= 3; i++) {
                dot(x - dx * i + dy * i, y - dy * i + dx * i, color);
                if (i > 0) dot(x - dx * i - dy * i, y - dy * i - dx * i, color);
            }
        }

        void dot(int x, int y, int color) { g.fill(x, y, x + 1, y + 1, color); }

        void stroke(int x1, int y1, int x2, int y2, int color, boolean dashed) {
            boolean horizontal = y1 == y2;
            int fixed = horizontal ? y1 : x1;
            double fixedMin = horizontal ? viewport.y() : viewport.x();
            double fixedMax = fixedMin + (horizontal ? viewport.height() : viewport.width());
            if (fixed < fixedMin - 1 || fixed > fixedMax) return;
            int start = horizontal ? Math.min(x1, x2) : Math.min(y1, y2);
            int end = horizontal ? Math.max(x1, x2) : Math.max(y1, y2);
            int min = (int) Math.floor(horizontal ? viewport.x() : viewport.y());
            int max = (int) Math.ceil(horizontal ? viewport.x() + viewport.width() : viewport.y() + viewport.height());
            end = Math.min(end + 1, max);
            start = dashed && start < min ? min - Math.floorMod(min - start, 7) : Math.max(start, min);
            for (int i = start; i < end; i += 7) {
                int limit = dashed ? Math.min(i + 3, end) : end;
                if (horizontal) g.fill(i, fixed, limit, fixed + 1, color);
                else g.fill(fixed, i, fixed + 1, limit, color);
                if (!dashed) break;
            }
        }

        private static int pixel(double value) { return (int) Math.floor(value); }
    }
}
