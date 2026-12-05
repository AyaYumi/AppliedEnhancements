package com.appliedenhancements.client.plan;

import appeng.api.client.AEKeyRendering;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AmountFormat;
import com.appliedenhancements.client.CraftingPlanAmountFormatter;
import com.appliedenhancements.plan.AelisPlanGraph;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** Native version of the preview's inspector: fixed header/footer and a scrollable body. */
final class AelisGraphInspector {
    private static final int SURFACE = 0xFFFCFAFE;
    private static final int DIVIDER = 0xFFE0D8EA;
    private static final int OUTLINE = 0xFFCFC4DB;
    private static final int CONTROL = 0xFFF2EDF8;

    record Area(int left, int top, int right, int bottom, boolean roomy, int stats, int deps, int noteHeight) {
        int inset() { return roomy ? 10 : 7; }
        int head() { return top + (roomy ? 29 : 22); }
        int bodyEnd() { return bottom - (roomy ? 23 : 2); }
        int summaryY() { return head() + inset(); }
        int summaryHeight() { return roomy ? 54 : 43; }
        int statTitleY() { return summaryY() + summaryHeight() + (roomy ? 17 : 11); }
        int statY() { return statTitleY() + 14; }
        int statStep() { return roomy ? 20 : 16; }
        int statEnd() { return statY() + stats * statStep() + 4; }
        int noteY() { return statEnd() + 7; }
        int dependencyTitleY() { return statEnd() + noteHeight + (roomy ? 16 : 11); }
        int dependencyY() { return dependencyTitleY() + 15; }
        int dependencyHeight() { return roomy ? 23 : 20; }
        int dependencyStep() { return dependencyHeight() + 4; }
        int contentEnd() {
            return dependencyY() + Math.max(1, deps) * dependencyStep() - 4 + inset();
        }
        int maxScroll() { return Math.max(0, contentEnd() - bodyEnd()); }
        int scroll(int scroll) { return net.minecraft.util.Mth.clamp(scroll, 0, maxScroll()); }
        int dependencyAt(double x, double y, int scroll) {
            double relative = y + scroll(scroll) - dependencyY();
            if (x < left + inset() || x >= right - inset() || y < head() || y >= bodyEnd() || relative < 0) return -1;
            int index = (int) relative / dependencyStep();
            return index < deps && relative - index * dependencyStep() < dependencyHeight() ? index : -1;
        }
        boolean overviewAt(double y, int scroll) {
            return y >= head() && y < bodyEnd() && y + scroll(scroll) >= summaryY()
                    && y + scroll(scroll) < statEnd();
        }
    }

    private AelisGraphInspector() {}

    static Area area(Font font, int left, int top, int right, int bottom, boolean fullscreen,
            AelisPlanRows.Row<AEKey> row, int deps) {
        boolean roomy = fullscreen && bottom - top >= 270;
        int noteHeight = row.missing().signum() > 0
                ? 17 + (font.lineHeight + 2) * font.split(missingNote(), right - left - (roomy ? 42 : 36)).size() : 0;
        return new Area(left, top, right, bottom, roomy, row.cyclic().signum() > 0 ? 5 : 4, deps, noteHeight);
    }

    static void draw(GuiGraphics g, Minecraft minecraft, Font font, Area a, int scroll, int leftPos, int topPos,
            int hovered, int selected, AelisPlanGraph graph, AelisGraphLayout.Drawing drawing,
            Map<Integer, AelisPlanRows.Row<AEKey>> rows, AelisGraphStyle.Card card, List<AelisPlanGraph.Edge> deps) {
        int x = a.left() + a.inset(), end = a.right() - a.inset();
        int offset = a.scroll(scroll);
        var row = rows.get(selected);
        AelisGraphStyle.rounded(g, a.left(), a.top(), a.right(), a.bottom(), AelisGraphStyle.PANEL, AelisGraphStyle.BORDER);
        int headerY = a.top() + (a.head() - a.top() - font.lineHeight) / 2;
        g.fill(a.left() + 1, a.head() - 1, a.right() - 1, a.head(), DIVIDER);
        AelisGraphStyle.panelIcon(g, x, headerY - 1, AelisGraphStyle.VIOLET);
        String index = number(selected + 1) + " / " + number(graph.keys().size());
        int badgeWidth = font.width(index) + 10;
        badge(g, font, index, end - badgeWidth, headerY - 3, badgeWidth, CONTROL, OUTLINE, AelisGraphStyle.MUTED);
        AelisGraphStyle.clipped(g, font, label("details").getString(), x + 18, headerY,
                end - badgeWidth - x - 22, AelisGraphStyle.INK);

        g.enableScissor(leftPos + a.left() + 1, topPos + a.head(), leftPos + a.right() - 1, topPos + a.bodyEnd());
        summary(g, minecraft, font, a, row, card, x, end, a.summaryY() - offset);
        int titleY = a.statTitleY() - offset;
        g.drawString(font, label("quantities"), x, titleY, AelisGraphStyle.INK, false);
        int stat = a.statY() - offset, step = a.statStep();
        AelisGraphStyle.rounded(g, x, stat, end, a.statEnd() - offset, SURFACE, OUTLINE);
        drawStat(g, font, row.key(), "demand", row.demand(), x, end, stat + 2, step, AelisGraphStyle.INK);
        drawStat(g, font, row.key(), "craft", row.craft(), x, end, stat + 2 + step, step, AelisGraphStyle.INK);
        drawStat(g, font, row.key(), "stored", row.stored(), x, end, stat + 2 + 2 * step, step, AelisGraphStyle.INK);
        drawStat(g, font, row.key(), "missing", row.missing(), x, end, stat + 2 + 3 * step, step, AelisGraphStyle.AMBER);
        if (a.stats() == 5) {
            drawStat(g, font, row.key(), "cyclic", row.cyclic(), x, end, stat + 2 + 4 * step, step, AelisGraphStyle.PINK);
        }
        for (int i = 1; i < a.stats(); i++) {
            int yy = stat + 2 + i * step;
            g.fill(x + 7, yy, end - 7, yy + 1, DIVIDER);
        }
        if (a.noteHeight() > 0) {
            int y = a.noteY() - offset;
            AelisGraphStyle.rounded(g, x, y, end, y + a.noteHeight() - 7, 0xFFFFF4E8, 0xFFE7C9A8);
            g.drawString(font, "!", x + 7, y + 5, AelisGraphStyle.AMBER, false);
            int yy = y + 5;
            for (var line : font.split(missingNote(), end - x - 22)) {
                g.drawString(font, line, x + 16, yy, AelisGraphStyle.AMBER, false);
                yy += font.lineHeight + 2;
            }
        }

        int depTitle = a.dependencyTitleY() - offset;
        g.drawString(font, label("dependencies"), x, depTitle, AelisGraphStyle.INK, false);
        String count = number(deps.size());
        g.drawString(font, count, end - font.width(count), depTitle, AelisGraphStyle.MUTED, false);
        int firstY = a.dependencyY() - offset;
        if (deps.isEmpty()) {
            AelisGraphStyle.rounded(g, x, firstY, end, firstY + a.dependencyHeight(), SURFACE, OUTLINE);
            AelisGraphStyle.clipped(g, font, label("no_dependencies").getString(), x + 8,
                    firstY + (a.dependencyHeight() - font.lineHeight) / 2, end - x - 16, AelisGraphStyle.MUTED);
        }
        for (int i = Math.max(0, (a.head() - firstY) / a.dependencyStep()); i < deps.size(); i++) {
            int y = firstY + i * a.dependencyStep();
            if (y >= a.bodyEnd()) break;
            if (y + a.dependencyHeight() <= a.head()) continue;
            var edge = deps.get(i);
            var input = rows.get(edge.input());
            boolean internal = !edge.alternative() && drawing.groupOf()[edge.input()] == drawing.groupOf()[selected];
            dependency(g, minecraft, font, x, end, y, a.dependencyHeight(), input, internal, edge.alternative(), i == hovered);
        }
        g.disableScissor();

        if (a.maxScroll() > 0) {
            int track = a.bodyEnd() - a.head() - 6;
            int thumb = Math.max(9, track * track / (track + a.maxScroll()));
            int y = a.head() + 3 + (track - thumb) * offset / a.maxScroll();
            g.fill(a.right() - 4, a.head() + 3, a.right() - 2, a.bodyEnd() - 3, DIVIDER);
            g.fill(a.right() - 4, y, a.right() - 2, y + thumb, 0xFFAD9BC4);
        }
        if (a.roomy()) {
            int y = a.bodyEnd();
            g.fill(x, y, end, y + 1, DIVIDER);
            g.drawString(font, "ⓘ", x, y + 8, AelisGraphStyle.VIOLET, false);
            AelisGraphStyle.clipped(g, font, label("details_hint").getString(), x + 14, y + 8,
                    end - x - 14, AelisGraphStyle.MUTED);
        }
    }

    private static void summary(GuiGraphics g, Minecraft minecraft, Font font, Area a, AelisPlanRows.Row<AEKey> row,
            AelisGraphStyle.Card card, int x, int end, int y) {
        int h = a.summaryHeight(), tile = a.roomy() ? 29 : 22;
        int tileX = x + 7, tileY = y + (h - tile) / 2;
        AelisGraphStyle.rounded(g, x, y, end, y + h, card.fill(), OUTLINE);
        AelisGraphStyle.rounded(g, tileX, tileY, tileX + tile, tileY + tile, SURFACE, DIVIDER);
        int left = tileX + tile + 7, width = end - left - 7;
        AelisGraphStyle.clipped(g, font, row.name(), left, y + (a.roomy() ? 8 : 5), width, AelisGraphStyle.INK);
        String id = row.key().getId().toString();
        AelisGraphStyle.clipped(g, font, id, left, y + (a.roomy() ? 20 : 16), width, AelisGraphStyle.MUTED);
        String status = card.status().getString();
        badge(g, font, status, left, y + (a.roomy() ? 34 : 26), Math.min(width, 10 + font.width(status)),
                SURFACE, OUTLINE, card.ink());
        if (a.roomy()) {
            g.pose().pushPose();
            g.pose().translate(tileX + 4, tileY + 4, 0);
            g.pose().scale(1.3125F, 1.3125F, 1);
            AEKeyRendering.drawInGui(minecraft, g, 0, 0, row.key());
            g.pose().popPose();
        } else {
            AEKeyRendering.drawInGui(minecraft, g, tileX + 3, tileY + 3, row.key());
        }
    }

    private static void drawStat(GuiGraphics g, Font font, AEKey material, String key, BigInteger value,
            int x, int end, int y, int step, int color) {
        int left = x + 8, right = end - 8;
        int maxAmount = (right - left) / 2;
        String amount = CraftingPlanAmountFormatter.format(material, value, AmountFormat.FULL);
        if (font.width(amount) > maxAmount) amount = CraftingPlanAmountFormatter.format(material, value, AmountFormat.SLOT);
        int width = Math.min(maxAmount, font.width(amount));
        int baseline = y + (step - font.lineHeight) / 2;
        if (color == AelisGraphStyle.PINK || color == AelisGraphStyle.AMBER && value.signum() > 0) {
            g.fill(x + 2, y + 1, x + 4, y + step, color);
        }
        AelisGraphStyle.clipped(g, font, label("stat." + key).getString(), left, baseline,
                right - left - width - 5, AelisGraphStyle.MUTED);
        AelisGraphStyle.clipped(g, font, amount, right - width, baseline, width,
                value.signum() == 0 ? AelisGraphStyle.MUTED : color);
    }

    private static void dependency(GuiGraphics g, Minecraft minecraft, Font font, int x, int end, int y, int height,
            AelisPlanRows.Row<AEKey> row, boolean internal, boolean optional, boolean hovered) {
        int fill = internal ? 0xFFF8E8F2 : CONTROL;
        int ink = internal ? AelisGraphStyle.PINK : AelisGraphStyle.VIOLET;
        int border = hovered ? ink : OUTLINE;
        if (hovered) fill = internal ? 0xFFF4DCEA : 0xFFEAE0F4;
        AelisGraphStyle.rounded(g, x, y, end, y + height, fill, border);
        int icon = y + (height - 16) / 2;
        g.fill(x + 4, icon - 1, x + 22, icon + 17, SURFACE);
        AEKeyRendering.drawInGui(minecraft, g, x + 5, icon, row.key());
        int base = y + (height - font.lineHeight) / 2;
        String tag = internal ? "↻" : optional ? "┄" : "";
        int tagWidth = tag.isEmpty() ? 0 : font.width(tag) + 7;
        AelisGraphStyle.clipped(g, font, row.name(), x + 27, base, end - x - 43 - tagWidth, AelisGraphStyle.INK);
        if (!tag.isEmpty()) g.drawString(font, tag, end - 14 - tagWidth, base, ink, false);
        g.drawString(font, "›", end - 10, base, ink, false);
    }

    private static void badge(GuiGraphics g, Font font, String text, int x, int y, int width, int fill, int outline, int ink) {
        AelisGraphStyle.rounded(g, x, y, x + width, y + 14, fill, outline);
        AelisGraphStyle.clipped(g, font, text, x + 5, y + 3, width - 10, ink);
    }

    private static Component label(String key) { return AelisGraphStyle.label(key); }
    private static Component missingNote() { return label("missing_note"); }
    private static String number(int n) { return n < 10 ? "0" + n : Integer.toString(n); }
}
