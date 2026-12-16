package com.appliedenhancements.client.plan;

import appeng.api.client.AEKeyRendering;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AmountFormat;
import com.appliedenhancements.api.AelisCycleSeedPolicy;
import com.appliedenhancements.client.CraftingPlanAmountFormatter;
import com.appliedenhancements.client.plan.AelisGraphInteraction.Bounds;
import com.appliedenhancements.client.plan.AelisGraphLayout.Orientation;
import com.appliedenhancements.client.plan.AelisGraphScene.Arrow;
import com.appliedenhancements.client.plan.AelisGraphScene.Chain;
import com.appliedenhancements.client.plan.AelisGraphScene.Segment;
import com.appliedenhancements.client.plan.AelisGraphScene.Visible;
import com.appliedenhancements.client.plan.AelisGraphScene.Wire;
import com.appliedenhancements.client.plan.AelisGraphScene.WireKind;
import com.appliedenhancements.plan.AelisPlanGraph;
import java.math.BigInteger;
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
    static final int AMBER_BRIGHT = 0xFFC26415;
    static final int BLUE = 0xFF3F5F9B;
    static final int TEAL = 0xFF276E8E;
    static final int GREEN = 0xFF356C54;
    static final int CATALYST = 0xFF1E6B52;
    private static final int CATALYST_BORDER = 0xFF5CA88B;
    private static final int CATALYST_FILL = 0xFFF2FBF7;
    private static final int CATALYST_PILL_FILL = 0xFFE3F5EE;
    private static final int CATALYST_PILL_BORDER = 0xFF8CCBB3;
    private static final int MAIN_BORDER = 0xFFC06A9E;
    private static final int MAIN_PILL_FILL = 0xFFFCE9F4;
    private static final int MAIN_PILL_BORDER = 0xFFDCA4C4;
    private static final int CARRIER_INK = 0xFF8A6D82;
    private static final int CARRIER_BORDER = 0xFFC799B6;
    private static final int CARRIER_FILL = 0xFFFBF6FA;
    private static final int CYCLE_BORDER = 0xFFC084A9;
    private static final double OVERVIEW_ZOOM = 0.32;
    private static final int DENSE_MARKS = 4096;

    // Ink indices used by both direct rendering and dense rasterizer.
    private static final int DIMMED = 0, ALTERNATIVE = 1, ALTERNATIVE_ARROW = 2, LONG_SPAN = 3,
            ORDINARY = 4, CARRIER_DOWN = 5, INTERNAL = 6, CATALYST_WIRE = 7, DOWNSTREAM = 8,
            UPSTREAM = 9, MISSING = 10, CYCLE_BAR = 11, NODE_BAR = 12, FOCUS_BAR = 13;
    private static final int[] WIRE_INKS = {
            0xFFD8D2E3, 0xFF8A8099, 0xFF8A8099, 0xFFB9B1CA,
            0xFF7D7896, 0xFFB87BA0, PINK, CATALYST, TEAL, VIOLET, AMBER_BRIGHT
    };
    private static final int[] OVERVIEW_INKS = {
            0xFFE2DCEB, 0xFFCFC6D7, 0xFFCFC6D7, 0xFFD4CCE0,
            0xFFBEB6D0, 0xFFD8AFC9, 0xFFD1A1C3, CATALYST, TEAL, VIOLET, AMBER,
            CYCLE_BORDER, 0xFF9E8AB8, VIOLET
    };

    private final Raster raster = new Raster();

    record Card(List<FormattedCharSequence> name, Component status, String amount, int ink, int fill,
            int cardBorder, AelisGraphLayout.NodeSize size, float storedRatio, float craftRatio,
            float missingRatio, boolean slim, boolean mainCatalytic, Component seedBadge,
            int seedInk, int seedFill, int seedBorder) {
        Card(List<FormattedCharSequence> name, Component status, String amount, int ink, int fill,
                AelisGraphLayout.NodeSize size, float storedRatio, float craftRatio, float missingRatio) {
            this(name, status, amount, ink, fill, BORDER, size, storedRatio, craftRatio, missingRatio,
                    false, false, null, 0, 0, 0);
        }
    }

    static Component label(String id, Object... args) {
        return Component.translatable("gui.appliedenhancements.plan.tree." + id, args);
    }

    static float ratio(BigInteger part, BigInteger total) {
        if (part.signum() <= 0 || total.signum() <= 0) return 0F;
        if (part.compareTo(total) >= 0) return 1F;
        int shift = Math.max(0, total.bitLength() - 48);
        double p = part.shiftRight(shift).doubleValue();
        double t = total.shiftRight(shift).doubleValue();
        return t <= 0 ? 0F : (float) net.minecraft.util.Mth.clamp(p / t, 0.0, 1.0);
    }

    static Card card(Font font, AelisPlanRows.Row<AEKey> row, boolean target, boolean large) {
        return card(font, row, target, large, null);
    }

    static Card card(Font font, AelisPlanRows.Row<AEKey> row, boolean target, boolean large,
            AelisGraphCycleRoles.NodeRole role) {
        var demand = row.demand();
        if (!large && role != null && role.inCycle()) {
            if (role.intermediate()) {
                var tag = label("cycle.carrier_badge");
                int width = net.minecraft.util.Mth.clamp(28 + Math.min(100, font.width(row.name())) + 10 + font.width(tag), 104, 144);
                var name = List.of(FormattedCharSequence.forward(row.name(), net.minecraft.network.chat.Style.EMPTY));
                return new Card(name, tag, "", CARRIER_INK, CARRIER_FILL, CARRIER_BORDER,
                        new AelisGraphLayout.NodeSize(width, 24),
                        ratio(row.stored(), demand), ratio(row.craft(), demand), ratio(row.missing(), demand),
                        true, false, null, 0, 0, 0);
            }
            if (role.mainRecipe()) {
                boolean isMissing = row.missing().signum() > 0;
                boolean pureCatalyst = role.catalyst() && !role.deliversExternally() && !target;
                int ink = isMissing ? AMBER : pureCatalyst ? CATALYST : PINK;
                int fill = isMissing ? 0xFFFFF3E0 : pureCatalyst ? CATALYST_FILL : 0xFFFFF4FA;
                int border = isMissing ? AMBER_BRIGHT : pureCatalyst ? CATALYST_BORDER : MAIN_BORDER;
                var status = label("cycle.main_badge");

                Component seedBadge = null;
                int seedInk = CATALYST, seedFill = CATALYST_PILL_FILL, seedBorder = CATALYST_PILL_BORDER;
                if (role.seedShortfall().signum() > 0) {
                    seedBadge = label("cycle.seed_short_badge",
                            CraftingPlanAmountFormatter.format(row.key(), role.seedShortfall(), AmountFormat.SLOT));
                    seedInk = AMBER;
                    seedFill = 0xFFFFECD2;
                    seedBorder = 0xFFDFA76C;
                } else if (role.seedRequired().signum() > 0) {
                    seedBadge = label("cycle.seed_keep_badge",
                            CraftingPlanAmountFormatter.format(row.key(), role.seedRequired(), AmountFormat.SLOT),
                            CraftingPlanAmountFormatter.format(row.key(), role.retained(), AmountFormat.SLOT));
                } else if (role.retained().signum() > 0) {
                    seedBadge = label("cycle.keep_only_badge",
                            CraftingPlanAmountFormatter.format(row.key(), role.retained(), AmountFormat.SLOT));
                } else if (role.catalyst()) {
                    seedBadge = label("cycle.catalyst_badge");
                }

                BigInteger shownAmount = isMissing ? row.missing()
                        : role.delivered().signum() > 0 ? role.delivered()
                        : row.cyclic().signum() > 0 ? row.cyclic()
                        : demand;
                String count = shownAmount.signum() == 0 ? ""
                        : "×" + CraftingPlanAmountFormatter.format(row.key(), shownAmount, AmountFormat.SLOT);
                int statusW = font.width(status) + 8;
                int seedW = seedBadge == null ? 0 : font.width(seedBadge) + 8;
                int countW = count.isEmpty() ? 0 : font.width(count) + 6;
                int bottomW = 14 + statusW + (seedW > 0 ? seedW + 4 : 0) + countW;
                int width = Math.max(136, Math.max(42 + Math.min(136, font.width(row.name())), bottomW));
                var name = font.split(Component.literal(row.name()), width - 40);
                int height = 27 + Math.max(22, name.size() * (font.lineHeight + 1));
                return new Card(name, status, count, ink, fill, border,
                        new AelisGraphLayout.NodeSize(width, height),
                        ratio(row.stored(), demand), ratio(row.craft(), demand), ratio(row.missing(), demand),
                        false, true, seedBadge, seedInk, seedFill, seedBorder);
            }
        }
        var amount = demand;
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
        int width = large ? AelisGraphLayout.LARGE_SIZE.width()
                : Math.max(102, Math.max(44 + Math.min(126, font.width(row.name())),
                        22 + font.width(status) + font.width(count)));
        var name = font.split(Component.literal(row.name()), width - 44);
        if (large && name.size() > 2) name = name.subList(0, 2);
        int height = 24 + Math.max(22, name.size() * (font.lineHeight + 1));
        return new Card(name, status, count, ink, fill, BORDER,
                large ? AelisGraphLayout.LARGE_SIZE : new AelisGraphLayout.NodeSize(width, height),
                ratio(row.stored(), demand), ratio(row.craft(), demand), ratio(row.missing(), demand),
                false, false, null, 0, 0, 0);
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
                    g.fill(x, y, x + 1, y + 1, 0xFFD4C9E4);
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

    static void supplyBar(GuiGraphics g, int x, int y, int width, Card card, boolean dimmed) {
        if (width <= 2) return;
        int track = dimmed ? 0xFFE5DFEE : 0xFFE0D8EB;
        g.fill(x, y, x + width, y + 2, track);
        int storedW = Math.round(width * card.storedRatio());
        int craftW = Math.round(width * card.craftRatio());
        int missingW = Math.round(width * card.missingRatio());
        if (card.missingRatio() > 0 && missingW == 0) missingW = 1;
        if (card.craftRatio() > 0 && craftW == 0) craftW = 1;
        if (card.storedRatio() > 0 && storedW == 0) storedW = 1;
        int cur = x;
        int end = x + width;
        if (storedW > 0 && cur < end) {
            int seg = Math.min(storedW, end - cur);
            g.fill(cur, y, cur + seg, y + 2, dimmed ? 0xFFAEC8BC : GREEN);
            cur += seg;
        }
        if (craftW > 0 && cur < end) {
            int seg = Math.min(craftW, end - cur);
            g.fill(cur, y, cur + seg, y + 2, dimmed ? 0xFFAAB8D4 : BLUE);
            cur += seg;
        }
        if (missingW > 0 && cur < end) {
            int seg = Math.min(missingW, end - cur);
            g.fill(cur, y, cur + seg, y + 2, dimmed ? 0xFFD9B694 : AMBER_BRIGHT);
        }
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
        // Activate full causal chain highlighting & dimming when a non-root node is selected.
        boolean chainFocus = selected >= 0 && selected != graph.root();
        Chain chain = chainFocus ? scene.chainFor(selected) : null;

        g.drawManaged(() -> {
            if (overview) {
                raster.draw(g, scene, visible, missing, selected, chain, viewport, zoom, true);
                return;
            }
            var wires = new Wires(g, viewport);
            if (layerGuides) guides(g, font, scene, wires);
            for (int i = 0; i < visible.cycles.size(); i++) {
                var cycle = scene.cycleInPaintOrder(visible.cycles.getInt(i));
                boolean cycleDim = chain != null && cycle.group().nodes().stream().noneMatch(chain::isRelatedNode);
                var summary = scene.cycleRoles().summaryForGroup(cycle.group().nodes());
                group(g, font, cycle.group(), cycle.bounds(), cycleDim, summary);
            }
            if (visible.marks.size() > DENSE_MARKS) {
                raster.draw(g, scene, visible, missing, selected, chain, viewport, zoom, false);
            } else {
                visible.orderMarks();
                // Pass 1: background / dimmed / ordinary wires.
                // Pass 2: highlighted upstream, downstream, missing and cycle wires drawn on top!
                for (int pass = 0; pass < 2; pass++) {
                    boolean foreground = pass == 1;
                    Wire lastWire = null;
                    int ink = 0;
                    boolean drawThis = false;
                    boolean dashed = false;
                    for (int i = 0; i < visible.marks.size(); i++) {
                        var mark = scene.markInPaintOrder(visible.marks.getInt(i));
                        if (mark.wire() != lastWire) {
                            lastWire = mark.wire();
                            ink = wireInk(lastWire, missing, selected, chain, false);
                            boolean isFg = ink >= CARRIER_DOWN;
                            drawThis = isFg == foreground;
                            dashed = isDashedWire(lastWire);
                        }
                        if (!drawThis) continue;
                        int color = WIRE_INKS[ink];
                        if (mark instanceof Segment segment) {
                            wires.stroke(segment.horizontal(), segment.fixed(), segment.start(), segment.end(),
                                    color, dashed);
                        } else if (mark instanceof Arrow arrow) {
                            wires.arrow(arrow, color);
                        }
                    }
                }
            }
        });
        if (overview) return;
        // Draw tiny catalyst tag on horizontal catalyst wires when zoomed in enough.
        if (zoom >= 0.6 && visible.marks.size() <= DENSE_MARKS) {
            String catTag = label("cycle.wire_catalyst").getString();
            int tagW = font.width(catTag) + 6;
            for (int i = 0; i < visible.marks.size(); i++) {
                var mark = scene.markInPaintOrder(visible.marks.getInt(i));
                if (mark instanceof Segment seg && seg.horizontal() && seg.wire().kind() == WireKind.CATALYST) {
                    int span = seg.end() - seg.start();
                    if (span >= tagW + 4) {
                        boolean dimmed = chain != null && !chain.isRelatedNode(seg.wire().from())
                                && !chain.isRelatedNode(seg.wire().to());
                        int cx = (seg.start() + seg.end() - tagW) / 2;
                        int cy = seg.fixed() - 13;
                        rounded(g, cx, cy, cx + tagW, cy + 11,
                                dimmed ? 0xFFF3F6F4 : CATALYST_PILL_FILL,
                                dimmed ? 0xFFC5DDD3 : CATALYST_PILL_BORDER);
                        g.drawString(font, catTag, cx + 3, cy + 2, dimmed ? 0xFF8AA89C : CATALYST, false);
                    }
                }
            }
        }
        for (int i = 0; i < visible.nodes.size(); i++) {
            var box = scene.nodeInPaintOrder(visible.nodes.getInt(i));
            int node = box.node();
            if (dragged != null && dragged.node() == node) continue;
            var card = cards.apply(node);
            if (card != null) {
                boolean isMatch = highlights.contains(node);
                boolean dimmed = chain != null && !chain.isRelatedNode(node) && !isMatch;
                int relationAccent = chain == null ? 0
                        : chain.isUpstreamNode(node) ? VIOLET
                        : chain.isDownstreamNode(node) ? (missing.test(node) ? AMBER_BRIGHT : TEAL) : 0;
                drawCard(g, minecraft, font, graph.keys().get(node), box, card,
                        selected == node, isMatch, dimmed, relationAccent,
                        scene.canFoldNode(node), scene.foldedCount(node));
            }
        }
        if (dragged != null) {
            int node = dragged.node();
            drawCard(g, minecraft, font, graph.keys().get(node), dragged, cards.apply(node),
                    true, false, false, 0, scene.canFoldNode(node), scene.foldedCount(node));
        }
    }

    /** Compact navigation minimap drawn in screen space inside the bottom-right corner of the canvas. */
    record Minimap(int left, int top, int width, int height, double scale, double originX, double originY) {
        boolean contains(double x, double y) {
            return x >= left && x < left + width && y >= top && y < top + height;
        }
        double worldX(double localX) { return originX + (localX - left - 4) / scale; }
        double worldY(double localY) { return originY + (localY - top - 4) / scale; }
    }

    static Minimap minimap(AelisGraphScene scene, int canvasLeft, int canvasTop, int canvasRight, int canvasBottom) {
        if (scene == null || canvasRight - canvasLeft < 280 || canvasBottom - canvasTop < 160) return null;
        var b = scene.bounds();
        if (b == null || b.width() <= 0 || b.height() <= 0) return null;
        int w = 96, h = 62;
        int left = canvasRight - w - 8;
        int top = canvasBottom - h - 8;
        double scale = Math.min((w - 8.0) / Math.max(1.0, b.width()), (h - 8.0) / Math.max(1.0, b.height()));
        return new Minimap(left, top, w, h, scale, b.x(), b.y());
    }

    static void drawMinimap(GuiGraphics g, Minimap map, AelisGraphScene scene, IntPredicate missing,
            int selected, Bounds viewport) {
        if (map == null || scene == null) return;
        rounded(g, map.left(), map.top(), map.left() + map.width(), map.top() + map.height(),
                0xE8F6F2FB, BORDER);
        int count = scene.visibleNodeCount();
        int step = Math.max(1, count / 600);
        for (int i = 0; i < count; i += step) {
            var box = scene.nodeInPaintOrder(i);
            int nx = map.left() + 4 + (int) ((box.x() - map.originX()) * map.scale());
            int ny = map.top() + 4 + (int) ((box.y() - map.originY()) * map.scale());
            int nw = Math.max(2, (int) Math.ceil(box.width() * map.scale()));
            int nh = Math.max(2, (int) Math.ceil(box.height() * map.scale()));
            int color = box.node() == selected ? VIOLET
                    : missing.test(box.node()) ? AMBER_BRIGHT
                    : scene.cycle(box.node()) != null ? PINK : 0xFFA599BA;
            g.fill(nx, ny, Math.min(map.left() + map.width() - 2, nx + nw),
                    Math.min(map.top() + map.height() - 2, ny + nh), color);
        }
        // Current viewport rectangle.
        int vx1 = net.minecraft.util.Mth.clamp(map.left() + 4 + (int) ((viewport.x() - map.originX()) * map.scale()),
                map.left() + 2, map.left() + map.width() - 3);
        int vy1 = net.minecraft.util.Mth.clamp(map.top() + 4 + (int) ((viewport.y() - map.originY()) * map.scale()),
                map.top() + 2, map.top() + map.height() - 3);
        int vx2 = net.minecraft.util.Mth.clamp(map.left() + 4 + (int) ((viewport.x() + viewport.width() - map.originX()) * map.scale()),
                vx1 + 2, map.left() + map.width() - 2);
        int vy2 = net.minecraft.util.Mth.clamp(map.top() + 4 + (int) ((viewport.y() + viewport.height() - map.originY()) * map.scale()),
                vy1 + 2, map.top() + map.height() - 2);
        g.fill(vx1, vy1, vx2, vy2, 0x2669509B);
        g.fill(vx1, vy1, vx2, vy1 + 1, VIOLET);
        g.fill(vx1, vy2 - 1, vx2, vy2, VIOLET);
        g.fill(vx1, vy1, vx1 + 1, vy2, VIOLET);
        g.fill(vx2 - 1, vy1, vx2, vy2, VIOLET);
    }

    void invalidate() { raster.cachedVisible = null; }

    private static boolean isDashedWire(Wire wire) {
        return wire.alternative() || wire.kind() == WireKind.CATALYST || wire.kind() == WireKind.CARRIER_DOWN;
    }

    private static int wireInk(Wire wire, IntPredicate missing, int selected, Chain chain, boolean overview) {
        if (chain != null) {
            boolean up = chain.isUpstreamWire(wire);
            boolean down = chain.isDownstreamWire(wire);
            if (wire.internal() && (chain.isRelatedNode(wire.from()) || chain.isRelatedNode(wire.to()))) {
                return internalWireInk(wire);
            }
            if (up || down) {
                if (!overview && (missing.test(wire.to()) || (up && missing.test(selected)))) return MISSING;
                return up ? UPSTREAM : DOWNSTREAM;
            }
            return DIMMED;
        }
        if (wire.internal()) return internalWireInk(wire);
        if (wire.alternative()) return ALTERNATIVE;
        if (!overview && missing.test(wire.to())) return MISSING;
        if (wire.from() == selected || wire.to() == selected) return UPSTREAM;
        return wire.longSpan() ? LONG_SPAN : ORDINARY;
    }

    private static int internalWireInk(Wire wire) {
        return switch (wire.kind()) {
            case CATALYST, CARRIER_UP -> CATALYST_WIRE;
            case CARRIER_DOWN -> CARRIER_DOWN;
            case NORMAL -> INTERNAL;
        };
    }

    private static void guides(GuiGraphics g, Font font, AelisGraphScene scene, Wires wires) {
        var view = wires.viewport();
        if (scene.orientation() == Orientation.HORIZONTAL) {
            int top = (int) Math.ceil(view.y()) + 18;
            int bottom = (int) Math.floor(view.y() + view.height()) - 10;
            if (bottom <= top) return;
            for (int layer = scene.firstLayerAtOrAfter(view.x() - 32); layer < scene.layerCount(); layer++) {
                double x = scene.layerCoord(layer);
                if (x > view.x() + view.width()) break;
                boolean first = layer == 0;
                int xx = (int) x;
                if (!first) wires.stroke(false, xx - 18, top, bottom, 0xFFCFC2E0, true);
                g.fill(xx + 2, top - 11, xx + 18, top - 10, first ? VIOLET : 0xFFB6A7CD);
                g.drawString(font, "L" + (layer < 10 ? "0" : "") + layer, xx + 2, top - 9,
                        first ? VIOLET : MUTED, false);
            }
            return;
        }
        int left = (int) Math.ceil(view.x()) + 13;
        int right = (int) Math.floor(view.x() + view.width()) - 12;
        if (right <= left) return;
        for (int layer = scene.firstLayerAtOrAfter(view.y() - 24); layer < scene.layerCount(); layer++) {
            double y = scene.layerCoord(layer);
            if (y > view.y() + view.height()) break;
            boolean first = layer == 0;
            int yy = (int) y;
            if (!first) wires.stroke(true, yy - 19, left, right, 0xFFCFC2E0, true);
            g.fill(left, yy + 5, left + 1, yy + 18, first ? VIOLET : 0xFFB6A7CD);
            g.drawString(font, "L" + (layer < 10 ? "0" : "") + layer, left + 5, yy + 7,
                    first ? VIOLET : MUTED, false);
        }
    }

    private static void group(GuiGraphics g, Font font, AelisGraphLayout.Group group,
            AelisGraphInteraction.Bounds bounds, boolean dimmed, AelisGraphCycleRoles.GroupSummary summary) {
        int x = (int) Math.floor(bounds.x()), y = (int) Math.floor(bounds.y());
        int right = (int) Math.ceil(bounds.x() + bounds.width());
        int bottom = (int) Math.ceil(bounds.y() + bounds.height());
        int fill = dimmed ? 0xFFF7F2F6 : 0xFFFFEDF7;
        int border = dimmed ? 0xFFD9C7D4 : CYCLE_BORDER;
        int head = dimmed ? 0xFFEFE4EC : 0xFFF2D7E9;
        int ink = dimmed ? 0xFFA8839B : PINK;
        if (!dimmed) rounded(g, x + 1, y + 2, right + 1, bottom + 3, 0x20744872, 0x20744872);
        rounded(g, x, y, right, bottom, fill, border);
        g.fill(x + 2, y + 1, right - 2, group.collapsed() ? bottom - 1 : y + 16, head);
        if (!group.collapsed()) g.fill(x + 1, y + 16, right - 1, y + 17, dimmed ? 0xFFE2D3DE : 0xFFDAB3CC);
        g.drawString(font, "↻", x + 5, y + 5, ink, false);
        int titleRight = right - 16;
        if (!group.collapsed() && summary != null && right - x >= 156) {
            boolean preserve = summary.seedPolicy() == AelisCycleSeedPolicy.PRESERVE_MINIMUM;
            String policy = label(preserve ? "cycle.policy_preserve" : "cycle.policy_throughput").getString();
            int pw = font.width(policy) + 8;
            if (right - 16 - pw > x + 64) {
                int px = right - 16 - pw;
                int pFill = dimmed ? 0xFFF3F6F4 : preserve ? CATALYST_PILL_FILL : 0xFFFFF3E0;
                int pBorder = dimmed ? 0xFFC5DDD3 : preserve ? CATALYST_PILL_BORDER : 0xFFDFA76C;
                int pInk = dimmed ? 0xFF8AA89C : preserve ? CATALYST : AMBER;
                rounded(g, px, y + 2, right - 16, y + 15, pFill, pBorder);
                g.drawString(font, policy, px + 4, y + 5, pInk, false);
                titleRight = px - 5;
            }
        }
        String title = group.collapsed()
                ? label("cycle_folded", group.nodes().size()).getString()
                : summary != null
                        ? label("cycle.header", summary.catalystCount(), summary.mainRecipeCount()).getString()
                        : label("cycle", group.nodes().size()).getString();
        clipped(g, font, title, x + 17, y + 5, Math.max(12, titleRight - (x + 17)), ink);
        g.drawString(font, group.collapsed() ? "+" : "−", right - 11, y + 5, ink, false);
    }

    private static void drawCard(GuiGraphics g, Minecraft minecraft, Font font, AEKey key,
            AelisGraphLayout.Box box, Card card, boolean selected, boolean match, boolean dimmed,
            int relationAccent, boolean canFold, int foldedCount) {
        int x = (int) Math.floor(box.x()), y = (int) Math.floor(box.y());
        int right = x + box.width(), bottom = y + box.height();
        if (card.slim()) {
            drawSlimCarrierCard(g, minecraft, font, key, x, y, right, bottom, card, selected, match, dimmed, relationAccent);
            return;
        }
        if (!dimmed) rounded(g, x + 1, y + 2, right + 2, bottom + 3, 0xFFDED4EC, 0xFFDED4EC);
        if (selected || match) {
            rounded(g, x - 1, y - 1, right + 1, bottom + 1,
                    selected ? 0xFFE6D8F6 : 0xFFEBE1F1, selected ? VIOLET : 0xFFEBE1F1);
        }
        int fill = dimmed ? 0xFFF6F4F9 : card.fill();
        int border = dimmed ? 0xFFD7D2E2
                : selected || match ? card.ink()
                : relationAccent != 0 ? relationAccent : card.cardBorder();
        rounded(g, x, y, right, bottom, fill, border);

        rounded(g, x + 7, y + 5, x + 29, y + 27, 0xFFFCFAFE, dimmed ? 0xFFE4DFEC : 0xFFDAD1E6);
        AEKeyRendering.drawInGui(minecraft, g, x + 10, y + 8, key);

        int textColor = dimmed ? 0xFF8B879D : INK;
        int statusInk = dimmed ? 0xFF9E99AE : card.ink();
        for (int i = 0; i < card.name().size(); i++) {
            g.drawString(font, card.name().get(i), x + 33, y + 8 + i * (font.lineHeight + 1), textColor, false);
        }

        // Fold toggle badge in top-right corner for collapsible non-cyclic nodes.
        if (canFold) {
            if (foldedCount > 0) {
                String badge = "+" + foldedCount;
                int bw = Math.max(16, font.width(badge) + 6);
                int bx = right - bw - 3;
                rounded(g, bx, y + 3, right - 3, y + 14, dimmed ? 0xFFEBE6F2 : 0xFFE7DBF5,
                        dimmed ? 0xFFC8BFD8 : VIOLET);
                g.drawString(font, badge, bx + (bw - font.width(badge)) / 2, y + 5,
                        dimmed ? MUTED : VIOLET, false);
            } else if (!dimmed) {
                g.drawString(font, "▾", right - 10, y + 4, 0xFFA69CB8, false);
            }
        }

        if (card.mainCatalytic()) {
            // Compact catalytic card footer: [Main] [Seed X · Keep Y] ... [×Amount]
            supplyBar(g, x + 7, bottom - 18, right - x - 14, card, dimmed);
            int amountX = right - 6 - font.width(card.amount());
            int curX = x + 6;
            int pillY = bottom - 14;
            String mainText = card.status().getString();
            int mainW = font.width(mainText) + 6;
            if (curX + mainW < amountX - 2) {
                rounded(g, curX, pillY, curX + mainW, pillY + 11,
                        dimmed ? 0xFFF5EFF3 : MAIN_PILL_FILL,
                        dimmed ? 0xFFD9C7D4 : MAIN_PILL_BORDER);
                g.drawString(font, mainText, curX + 3, pillY + 2, dimmed ? 0xFFA8839B : PINK, false);
                curX += mainW + 3;
            }
            if (card.seedBadge() != null) {
                String seedText = card.seedBadge().getString();
                int avail = amountX - curX - 4;
                if (avail >= 16) {
                    int pillW = Math.min(avail, font.width(seedText) + 6);
                    rounded(g, curX, pillY, curX + pillW, pillY + 11,
                            dimmed ? 0xFFF2F5F4 : card.seedFill(),
                            dimmed ? 0xFFCEDAD5 : card.seedBorder());
                    clipped(g, font, seedText, curX + 3, pillY + 2, pillW - 6,
                            dimmed ? 0xFF8AA89C : card.seedInk());
                }
            }
            g.drawString(font, card.amount(), amountX, bottom - 12, statusInk, false);
            return;
        }

        // Stacked 2px supply progress bar (green = stored, blue = craft, amber = missing).
        supplyBar(g, x + 7, bottom - 16, right - x - 13, card, dimmed);

        g.fill(x + 8, bottom - 10, x + 11, bottom - 7, statusInk);
        int amountX = right - 6 - font.width(card.amount());
        clipped(g, font, card.status().getString(), x + 14, bottom - 12, amountX - x - 15, statusInk);
        g.drawString(font, card.amount(), amountX, bottom - 12, statusInk, false);
    }

    private static void drawSlimCarrierCard(GuiGraphics g, Minecraft minecraft, Font font, AEKey key,
            int x, int y, int right, int bottom, Card card, boolean selected, boolean match, boolean dimmed,
            int relationAccent) {
        if (selected || match) {
            rounded(g, x - 1, y - 1, right + 1, bottom + 1,
                    selected ? 0xFFE6D8F6 : 0xFFEBE1F1, selected ? VIOLET : 0xFFEBE1F1);
        }
        int fill = dimmed ? 0xFFF7F4F9 : card.fill();
        int border = dimmed ? 0xFFDDD5E2
                : selected || match ? VIOLET
                : relationAccent != 0 ? relationAccent : card.cardBorder();
        g.fill(x + 1, y + 1, right - 1, bottom - 1, fill);
        // Subtle dashed border for slim intermediate carrier chip.
        paintSpan(g, true, y, x + 2, right - 2, border, 5, 3, 0);
        paintSpan(g, true, bottom - 1, x + 2, right - 2, border, 5, 3, 0);
        paintSpan(g, false, x, y + 2, bottom - 2, border, 5, 3, 0);
        paintSpan(g, false, right - 1, y + 2, bottom - 2, border, 5, 3, 0);
        g.fill(x + 1, y + 1, x + 2, y + 2, border);
        g.fill(right - 2, y + 1, right - 1, y + 2, border);
        g.fill(x + 1, bottom - 2, x + 2, bottom - 1, border);
        g.fill(right - 2, bottom - 2, right - 1, bottom - 1, border);

        AEKeyRendering.drawInGui(minecraft, g, x + 5, y + 4, key);
        String tag = card.status().getString();
        int tagW = font.width(tag);
        int tagX = right - 5 - tagW;
        int textY = y + (bottom - y - font.lineHeight) / 2;
        int textColor = dimmed ? 0xFF9890A4 : 0xFF5D4B66;
        int tagColor = dimmed ? 0xFFB0A3B6 : card.ink();
        if (!card.name().isEmpty()) {
            String rawName = AEKeyRendering.getDisplayName(key).getString();
            clipped(g, font, rawName, x + 24, textY, Math.max(8, tagX - (x + 28)), textColor);
        }
        g.drawString(font, tag, tagX, textY, tagColor, false);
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
                Chain chain, Bounds view, double scale, boolean overview) {
            if (cachedVisible != visible || cachedOverview != overview || !view.equals(viewport) || zoom != scale
                    || cachedSelection != selected) {
                prepare(scene, visible, missing, selected, chain, view, scale, overview);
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
                Chain chain, Bounds view, double scale, boolean overview) {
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
                int ink = wireInk(mark.wire(), missing, selected, chain, overview);
                if (mark instanceof Segment segment) {
                    if (segment.horizontal()) {
                        add(ink, true, y(segment.fixed() + 0.5), x(segment.start()), x(segment.end() + 1));
                    } else {
                        add(ink, false, x(segment.fixed() + 0.5), y(segment.start()), y(segment.end() + 1));
                    }
                } else if (mark instanceof Arrow arrow) {
                    if (overview) {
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
                int ink = box.node() == selected ? FOCUS_BAR
                        : missing.test(box.node()) ? MISSING : NODE_BAR;
                bar(box.x(), box.y(), box.width(), box.height(), ink);
            }
        }

        private int x(double x) { return (int) Math.floor((x - viewport.x()) * zoom); }
        private int y(double y) { return (int) Math.floor((y - viewport.y()) * zoom); }

        private void bar(double left, double top, double w, double h, int ink) {
            int row = y(top + h / 2);
            int x1 = x(left), x2 = x(left + w);
            add(ink, true, row, x1, x2 + 1);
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
            int offset = fixed * (length + 1);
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
