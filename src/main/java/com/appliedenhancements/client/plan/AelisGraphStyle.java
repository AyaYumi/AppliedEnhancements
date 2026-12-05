package com.appliedenhancements.client.plan;

import appeng.api.client.AEKeyRendering;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AmountFormat;
import com.appliedenhancements.client.CraftingPlanAmountFormatter;
import com.appliedenhancements.client.plan.AelisGraphInteraction.Bounds;
import com.appliedenhancements.client.plan.AelisGraphScene.Arrow;
import com.appliedenhancements.client.plan.AelisGraphScene.Segment;
import com.appliedenhancements.client.plan.AelisGraphScene.Visible;
import com.appliedenhancements.client.plan.AelisGraphScene.Wire;
import com.appliedenhancements.plan.AelisPlanGraph;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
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
    private static final double OVERVIEW_ZOOM = 0.32;
    private static final int DENSE_MARKS = 4096;
    private static final int ALTERNATIVE = 0, ALTERNATIVE_ARROW = 1, ORDINARY = 2, INTERNAL = 3,
            MISSING = 4, FOCUSED = 5, CYCLE_BAR = 6, NODE_BAR = 7, FOCUS_BAR = 8;
    private static final int[] WIRE_INKS = {0xFF80758F, 0xFF80758F, 0xFF817D99, PINK, AMBER, VIOLET};
    private static final int[] OVERVIEW_INKS = {0xFFCFC6D7, 0xFFCFC6D7, 0xFFBEB6D0, 0xFFD1A1C3, AMBER, VIOLET,
            CYCLE_BORDER, 0xFF9E8AB8, VIOLET};
    private final Raster raster = new Raster();

    record Card(List<FormattedCharSequence> name, Component status, String amount, int ink, int fill,
            AelisGraphLayout.NodeSize size) {}

    static Component label(String id, Object... args) {
        return Component.translatable("gui.appliedenhancements.plan.tree." + id, args);
    }

    static Card card(Font font, AelisPlanRows.Row<AEKey> row, boolean target, boolean large) {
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
        int width = large ? AelisGraphLayout.LARGE_SIZE.width() : Math.max(96, Math.max(35 + Math.min(126, font.width(row.name())),
                22 + font.width(status) + font.width(count)));
        var name = font.split(Component.literal(row.name()), width - 35);
        if (large && name.size() > 2) name = name.subList(0, 2);
        int height = 23 + Math.max(22, name.size() * (font.lineHeight + 1));
        return new Card(name, status, count, ink, fill, large ? AelisGraphLayout.LARGE_SIZE : new AelisGraphLayout.NodeSize(width, height));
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

    static boolean overview(AelisPlanGraph graph, double zoom) {
        return zoom < (graph.keys().size() >= AelisGraphLayout.LARGE_GRAPH ? OVERVIEW_ZOOM : 0.20);
    }

    @SuppressWarnings("deprecation")
    void draw(GuiGraphics g, Minecraft minecraft, Font font, AelisPlanGraph graph,
            AelisGraphScene scene, IntFunction<Card> cards, IntPredicate missing, int selected, Set<Integer> highlights,
            boolean layerGuides, Bounds viewport, double zoom, AelisGraphLayout.Box dragged) {
        if (viewport.width() <= 0 || viewport.height() <= 0) return;
        var visible = scene.visible(viewport);
        boolean overview = overview(graph, zoom);
        g.drawManaged(() -> {
            if (overview) {
                raster.draw(g, scene, visible, missing, selected, viewport, zoom, true);
                return;
            }
            var wires = new Wires(g, viewport);
            if (layerGuides) guides(g, font, scene, wires);
            for (int i = 0; i < visible.cycles.size(); i++) {
                var cycle = scene.cycleInPaintOrder(visible.cycles.getInt(i));
                group(g, font, cycle.group(), cycle.bounds());
            }
            if (visible.marks.size() > DENSE_MARKS) {
                raster.draw(g, scene, visible, missing, selected, viewport, zoom, false);
            } else {
                visible.orderMarks();
                Wire lastWire = null;
                int color = 0;
                for (int i = 0; i < visible.marks.size(); i++) {
                    var mark = scene.markInPaintOrder(visible.marks.getInt(i));
                    if (mark.wire() != lastWire) {
                        lastWire = mark.wire();
                        color = WIRE_INKS[wireInk(lastWire, missing, selected, false)];
                    }
                    if (mark instanceof Segment segment) {
                        wires.stroke(segment.horizontal(), segment.fixed(), segment.start(), segment.end(),
                                color, lastWire.alternative());
                    } else if (mark instanceof Arrow arrow) {
                        wires.arrow(arrow, color);
                    }
                }
            }
        });
        if (overview) return;
        for (int i = 0; i < visible.nodes.size(); i++) {
            var box = scene.nodeInPaintOrder(visible.nodes.getInt(i));
            int node = box.node();
            if (dragged != null && dragged.node() == node) continue;
            var card = cards.apply(node);
            if (card != null) drawCard(g, minecraft, font, graph.keys().get(node), box, card,
                    selected == node, highlights.contains(node));
        }
        if (dragged != null) {
            int node = dragged.node();
            drawCard(g, minecraft, font, graph.keys().get(node), dragged, cards.apply(node), true, false);
        }
    }

    void invalidate() { raster.cachedVisible = null; }

    private static int wireInk(Wire wire, IntPredicate missing, int selected, boolean overview) {
        if (wire.internal()) return INTERNAL;
        if (wire.alternative()) return ALTERNATIVE;
        if (!overview && missing.test(wire.to())) return MISSING;
        return wire.from() == selected || wire.to() == selected ? FOCUSED : ORDINARY;
    }

    private static void guides(GuiGraphics g, Font font, AelisGraphScene scene, Wires wires) {
        var view = wires.viewport();
        int left = (int) Math.ceil(view.x()) + 13;
        int right = (int) Math.floor(view.x() + view.width()) - 12;
        if (right <= left) return;
        for (int layer = scene.firstLayerAtOrBelow(view.y() - 24); layer < scene.layerCount(); layer++) {
            double y = scene.layerY(layer);
            if (y > view.y() + view.height()) break;
            boolean first = layer == 0;
            int yy = (int) y;
            if (!first) wires.stroke(true, yy - 19, left, right, 0xFFCFC2E0, true);
            g.fill(left, yy + 5, left + 1, yy + 18, first ? VIOLET : 0xFFB6A7CD);
            g.drawString(font, "L" + (layer < 10 ? "0" : "") + layer, left + 5, yy + 7,
                    first ? VIOLET : MUTED, false);
        }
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
        int amountX = right - 6 - font.width(card.amount());
        clipped(g, font, card.status().getString(), x + 14, bottom - 12, amountX - x - 15, card.ink());
        g.drawString(font, card.amount(), amountX, bottom - 12, card.ink(), false);
    }

    static void clipped(GuiGraphics g, Font font, String value, int x, int y, int width, int color) {
        if (width <= 0) return;
        if (font.width(value) > width) value = font.plainSubstrByWidth(value, Math.max(0, width - font.width("…"))) + "…";
        g.drawString(font, value, x, y, color, false);
    }

    private record Wires(GuiGraphics g, Bounds viewport) {
        void arrow(Arrow arrow, int color) {
            for (int i = 0; i < Arrow.DOTS; i++) {
                int x = arrow.x(i), y = arrow.y(i);
                if (x + 1 > viewport.x() && x < viewport.x() + viewport.width()
                        && y + 1 > viewport.y() && y < viewport.y() + viewport.height()) {
                    g.fill(x, y, x + 1, y + 1, color);
                }
            }
        }

        void stroke(boolean horizontal, int fixed, int start, int end, int color, boolean dashed) {
            double fixedMin = horizontal ? viewport.y() : viewport.x();
            double fixedMax = fixedMin + (horizontal ? viewport.height() : viewport.width());
            if (fixed + 1 <= fixedMin || fixed >= fixedMax) return;
            double axisMin = horizontal ? viewport.x() : viewport.y();
            double axisMax = axisMin + (horizontal ? viewport.width() : viewport.height());
            int min = Math.max(start, (int) Math.floor(axisMin));
            int max = Math.min(end + 1, (int) Math.ceil(axisMax));
            if (min < max) paintSpan(g, horizontal, fixed, min, max, color,
                    dashed ? 7 : 0, 3, -start);
        }
    }

    private static void paintSpan(GuiGraphics g, boolean horizontal, int fixed, int from, int to,
            int color, int period, int dash, int phase) {
        if (period == 0) {
            fillSpan(g, horizontal, fixed, from, to, color);
        } else {
            for (int i = from - Math.floorMod(from + phase, period); i < to; i += period) {
                int end = Math.min(i + dash, to);
                if (end > from) fillSpan(g, horizontal, fixed, Math.max(i, from), end, color);
            }
        }
    }

    private static void fillSpan(GuiGraphics g, boolean horizontal, int fixed, int from, int to, int color) {
        if (horizontal) g.fill(from, fixed, to, fixed + 1, color);
        else g.fill(fixed, from, fixed + 1, to, color);
    }

    /** Pixel-space span union for the overview and crowded wire passes. Used only on the render thread. */
    private static final class Raster {
        private record Spans(BitSet rows, BitSet columns) {
            Spans() { this(new BitSet(), new BitSet()); }
        }
        private final Spans[] layers = new Spans[OVERVIEW_INKS.length];
        private Bounds viewport;
        private double zoom;
        private int width, height;
        private Visible cachedVisible;
        private boolean cachedOverview;
        private int cachedSelection;

        Raster() { Arrays.setAll(layers, i -> new Spans()); }

        void draw(GuiGraphics g, AelisGraphScene scene, Visible visible, IntPredicate missing, int selected,
                Bounds view, double scale, boolean overview) {
            if (cachedVisible != visible || cachedOverview != overview || !view.equals(viewport) || zoom != scale
                    || cachedSelection != selected) {
                prepare(scene, visible, missing, selected, view, scale, overview);
            }
            int[] palette = overview ? OVERVIEW_INKS : WIRE_INKS;
            g.pose().pushPose();
            try {
                g.pose().translate(view.x(), view.y(), 0);
                g.pose().scale((float) (1 / scale), (float) (1 / scale), 1);
                for (int i = 0; i < palette.length; i++) {
                    boolean dashed = !overview && i == ALTERNATIVE;
                    int period = dashed ? Math.max(3, (int) Math.round(7 * scale)) : 0;
                    int dash = Math.max(1, (int) Math.round(3 * scale));
                    paint(g, layers[i].rows(), width + 1, true, palette[i], period, dash, (int) Math.floor(view.x() * scale));
                    paint(g, layers[i].columns(), height + 1, false, palette[i], period, dash, (int) Math.floor(view.y() * scale));
                }
            } finally {
                g.pose().popPose();
            }
        }

        private void prepare(AelisGraphScene scene, Visible visible, IntPredicate missing, int selected,
                Bounds view, double scale, boolean overview) {
            viewport = view;
            zoom = scale;
            width = (int) Math.ceil(view.width() * scale);
            height = (int) Math.ceil(view.height() * scale);
            for (var layer : layers) {
                layer.rows().clear();
                layer.columns().clear();
            }
            cachedVisible = visible;
            cachedOverview = overview;
            cachedSelection = selected;
            for (int i = 0; i < visible.marks.size(); i++) {
                var mark = scene.markInPaintOrder(visible.marks.getInt(i));
                int ink = wireInk(mark.wire(), missing, selected, overview);
                if (mark instanceof Segment segment) {
                    if (segment.horizontal()) {
                        add(ink, true, y(segment.fixed() + 0.5), x(segment.start()), x(segment.end() + 1));
                    } else {
                        add(ink, false, x(segment.fixed() + 0.5), y(segment.start()), y(segment.end() + 1));
                    }
                } else if (mark instanceof Arrow arrow) {
                    if (overview) {
                        // A compact port stem meets the card or cycle bar even without an arrowhead.
                        int x = x(arrow.x(0) + 0.5);
                        add(ink, false, x, y(arrow.y(0) - 4), y(arrow.y(0) + 5));
                    } else {
                        if (ink == ALTERNATIVE) ink = ALTERNATIVE_ARROW;
                        for (int dot = 0; dot < Arrow.DOTS; dot++) {
                            int x = x(arrow.x(dot) + 0.5);
                            add(ink, true, y(arrow.y(dot) + 0.5), x, x + 1);
                        }
                    }
                }
            }
            if (!overview) return;
            var selectedCycle = scene.box(selected) == null ? scene.cycleBounds(selected) : null;
            for (int i = 0; i < visible.cycles.size(); i++) {
                var b = scene.cycleInPaintOrder(visible.cycles.getInt(i)).bounds();
                bar(b.x(), b.y(), b.width(), Math.min(b.height(), 16), b == selectedCycle ? FOCUS_BAR : CYCLE_BAR);
            }
            for (int i = 0; i < visible.nodes.size(); i++) {
                var box = scene.nodeInPaintOrder(visible.nodes.getInt(i));
                bar(box.x(), box.y(), box.width(), box.height(), box.node() == selected ? FOCUS_BAR : NODE_BAR);
            }
        }

        private int x(double x) { return (int) Math.floor((x - viewport.x()) * zoom); }
        private int y(double y) { return (int) Math.floor((y - viewport.y()) * zoom); }

        private void bar(double left, double top, double w, double h, int ink) {
            int row = y(top + h / 2);
            int x1 = x(left), x2 = x(left + w);
            add(ink, true, row, x1, x2 + 1);
            // The center bar meets the top and bottom ports; side ports meet its two end caps.
            int y1 = y(top), y2 = y(top + h) + 1;
            add(ink, false, x(left + w / 2), y1, y2);
            add(ink, false, x1, y1, y2);
            add(ink, false, x2, y1, y2);
            if (y1 < 0 && y2 > 0) add(ink, true, 0, x1, x2 + 1);
            if (y1 < height && y2 > height) add(ink, true, height - 1, x1, x2 + 1);
            if (x1 < 0 && x2 >= 0) add(ink, false, 0, y1, y2);
            if (x1 < width && x2 >= width) add(ink, false, width - 1, y1, y2);
        }

        private void add(int ink, boolean horizontal, int fixed, int from, int to) {
            int length = horizontal ? width : height;
            if (fixed < 0 || fixed >= (horizontal ? height : width)) return;
            int start = Math.max(0, from);
            int end = Math.min(length, Math.max(from + 1, to));
            if (start >= end) return;
            int offset = fixed * (length + 1); // Leave a zero sentinel between rows or columns.
            var bits = horizontal ? layers[ink].rows() : layers[ink].columns();
            bits.set(offset + start, offset + end);
        }

        private static void paint(GuiGraphics g, BitSet bits, int stride, boolean horizontal, int color,
                int period, int dash, int phase) {
            for (int start = bits.nextSetBit(0); start >= 0;) {
                int end = bits.nextClearBit(start);
                int from = start % stride;
                paintSpan(g, horizontal, start / stride, from, from + end - start, color, period, dash, phase);
                start = bits.nextSetBit(end);
            }
        }
    }
}
