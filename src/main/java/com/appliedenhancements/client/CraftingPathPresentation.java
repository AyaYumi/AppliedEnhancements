package com.appliedenhancements.client;

import com.github.appliedenhancements.integration.ae2.AelisCalculationPath;
import java.util.Objects;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.Component;
import com.github.appliedenhancements.integration.ae2.CraftingCalculationProgressSnapshot;

/** Calculation and result labels shared by the crafting confirmation screens. */
public final class CraftingPathPresentation {
    public static final int AELIS_TITLE_RGB = 0xE86FA7;

    private CraftingPathPresentation() {
    }

    public static Style titleStyle(AelisCalculationPath path) {
        Objects.requireNonNull(path, "path");
        return switch (path) {
            case AELIS -> Style.EMPTY.withColor(AELIS_TITLE_RGB);
            case AE2_FALLBACK -> Style.EMPTY.withColor(ChatFormatting.GOLD);
            case EXTERNAL -> Style.EMPTY.withColor(ChatFormatting.AQUA);
            case AE2_NATIVE -> Style.EMPTY.withColor(ChatFormatting.GRAY);
        };
    }

    public static Component progressTitle(
            CraftingCalculationProgressSnapshot progress) {
        Component phase = Component.translatable(
                "gui.appliedenhancements.calculation_progress.phase."
                        + progress.phase().name().toLowerCase(java.util.Locale.ROOT));
        String elapsed = formatDuration(progress.elapsedMillis());
        switch (progress.phase()) {
            case QUEUED, WAITING_SLOT, PREPARING -> {
                return Component.translatable("gui.appliedenhancements.calculation_progress.title_preparing",
                        phase, elapsed);
            }
        }
        Component engine = (progress.path() == AelisCalculationPath.AELIS
                ? Component.translatable("gui.appliedenhancements.calculation_progress.engine.aelis")
                : Component.literal("AE2"))
                .withStyle(ChatFormatting.GREEN);

        if (progress.hasKnownTotal()) {
            return Component.translatable(
                    "gui.appliedenhancements.calculation_progress.title_known",
                    engine,
                    phase,
                    formatCompact(progress.completedUnits()),
                    formatCompact(progress.totalUnits()),
                    elapsed);
        }
        return Component.translatable(
                "gui.appliedenhancements.calculation_progress.title_unknown",
                engine,
                phase,
                formatCompact(Math.max(
                        progress.processedSteps(), progress.discoveredNodes())),
                elapsed);
    }

    private static String formatCompact(long value) {
        if (value < 1_000) {
            return Long.toString(value);
        }
        String[] suffixes = { "K", "M", "B", "T", "Q" };
        double scaled = value;
        int suffix = -1;
        while (scaled >= 1_000 && suffix + 1 < suffixes.length) {
            scaled /= 1_000.0;
            suffix++;
        }
        String number = scaled >= 100 || scaled == Math.rint(scaled)
                ? "%.0f".formatted(scaled)
                : "%.1f".formatted(scaled);
        return number + suffixes[suffix];
    }

    public static String formatDuration(long elapsedMillis) {
        if (elapsedMillis < 1_000) {
            return elapsedMillis + "ms";
        }
        if (elapsedMillis < 10_000) {
            return "%.1fs".formatted(elapsedMillis / 1_000.0);
        }
        return elapsedMillis / 1_000 + "s";
    }
}
