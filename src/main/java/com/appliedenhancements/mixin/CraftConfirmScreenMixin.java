package com.appliedenhancements.mixin;

import appeng.client.gui.me.crafting.CraftConfirmScreen;
import com.appliedenhancements.client.CraftingPathPresentation;
import com.appliedenhancements.client.CraftingStorageFormatter;
import com.github.appliedenhancements.integration.ae2.CraftingCalculationProgressMenuBridge;
import com.github.appliedenhancements.integration.ae2.CraftingCalculationProgressPhase;
import com.github.appliedenhancements.integration.ae2.CraftingCalculationProgressSnapshot;
import com.appliedenhancements.network.ServerConfigSyncState;
import com.github.appliedenhancements.integration.ae2.AelisCalculationPath;
import com.github.appliedenhancements.integration.ae2.AelisCalculationPathMenuBridge;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = CraftConfirmScreen.class, remap = false)
public abstract class CraftConfirmScreenMixin {
    @ModifyArg(method = "updateBeforeRender", at = @At(value = "INVOKE",
            target = "Lappeng/client/gui/me/crafting/CraftConfirmScreen;setTextContent(Ljava/lang/String;Lnet/minecraft/network/chat/Component;)V",
            ordinal = 0), index = 1)
    private Component appliedenhancements$appendCalculationPath(Component title) {
        var screen = (CraftConfirmScreen) (Object) this;
        var plan = screen.getMenu().getPlan();
        if (plan == null
                && screen.getMenu() instanceof CraftingCalculationProgressMenuBridge progressBridge) {
            var progress = progressBridge.molecularmanipulator$getCalculationProgress();
            if (progress.phase() == CraftingCalculationProgressPhase.FAILED)
                return Component.translatable("gui.appliedenhancements.plan.failed");
            if (progress.phase() == CraftingCalculationProgressPhase.CANCELLED)
                return Component.translatable("gui.appliedenhancements.plan.cancelled");
            if (progress.phase() == CraftingCalculationProgressPhase.COMPLETED)
                return Component.translatable("gui.appliedenhancements.plan.receiving");
            if (progress.active() && ServerConfigSyncState.isProgressDisplayEnabled(screen.getMenu())) {
                return CraftingPathPresentation.progressTitle(progress);
            }
        }
        if (plan == null
                || !(screen.getMenu() instanceof AelisCalculationPathMenuBridge bridge)) {
            return title;
        }

        var path = bridge.molecularmanipulator$getCalculationPath();
        if (path != AelisCalculationPath.AELIS) {
            return title;
        }
        Component pathLabel = Component.translatable(
                "gui.appliedenhancements.calculation_result.path.aelis")
                .withStyle(CraftingPathPresentation.titleStyle(path));
        if (ServerConfigSyncState.isProgressDisplayEnabled(screen.getMenu())
                && screen.getMenu() instanceof CraftingCalculationProgressMenuBridge progressBridge) {
            var progress = progressBridge.molecularmanipulator$getCalculationProgress();
            if (progress.phase() == CraftingCalculationProgressPhase.COMPLETED) {
                return Component.translatable(
                        "gui.appliedenhancements.calculation_result.title_timed",
                        pathLabel,
                        appliedenhancements$formatPlanBytes(plan.getUsedBytes(), bridge),
                        CraftingPathPresentation.formatDuration(progress.elapsedMillis()));
            }
        }
        return Component.translatable(
                "gui.appliedenhancements.calculation_result.title",
                pathLabel,
                appliedenhancements$formatPlanBytes(plan.getUsedBytes(), bridge));
    }

    @org.spongepowered.asm.mixin.Unique
    private static String appliedenhancements$formatPlanBytes(long fallback, AelisCalculationPathMenuBridge bridge) {
        var exact = bridge.appliedenhancements$getBigIntegerBytes();
        return exact == null ? CraftingStorageFormatter.formatBytes(fallback) : CraftingStorageFormatter.formatBytes(exact);
    }

    @Inject(method = "drawFG", at = @At("TAIL"))
    private void appliedenhancements$drawCalculationProgress(
            GuiGraphics graphics,
            int offsetX,
            int offsetY,
            int mouseX,
            int mouseY,
            CallbackInfo callback) {
        var screen = (CraftConfirmScreen) (Object) this;
        if (!ServerConfigSyncState.isProgressDisplayEnabled(screen.getMenu())
                || screen.getMenu().getPlan() != null
                || !(screen.getMenu() instanceof CraftingCalculationProgressMenuBridge bridge)) {
            return;
        }
        var progress = bridge.molecularmanipulator$getCalculationProgress();
        if (progress.phase() == CraftingCalculationProgressPhase.IDLE) {
            return;
        }

        int x = 8;
        int y = 16;
        int width = 202;
        graphics.fill(x, y, x + width, y + 2, 0xFF343845);

        int color = appliedenhancements$progressColor(progress);
        if (progress.phase() == CraftingCalculationProgressPhase.COMPLETED) {
            graphics.fill(x, y, x + width, y + 2, color);
        } else if (progress.phase() == CraftingCalculationProgressPhase.FAILED
                || progress.phase() == CraftingCalculationProgressPhase.CANCELLED) {
            graphics.fill(x, y, x + width, y + 2, color);
        } else if (progress.hasKnownTotal()) {
            long total = progress.totalUnits();
            int filled = total == 0
                    ? width
                    : (int) Math.min(width,
                            Math.max(1, Math.ceil(
                                    (double) progress.completedUnits() * width / total)));
            graphics.fill(x, y, x + filled, y + 2, color);
        } else {
            int segmentWidth = 40;
            int travel = width - segmentWidth;
            long cycle = Math.max(1, travel * 2L);
            long phase = (Util.getMillis() / 18L) % cycle;
            int segmentX = phase <= travel
                    ? (int) phase
                    : (int) (cycle - phase);
            graphics.fill(
                    x + segmentX,
                    y,
                    x + segmentX + segmentWidth,
                    y + 2,
                    color);
        }
    }

    private static int appliedenhancements$progressColor(
            CraftingCalculationProgressSnapshot progress) {
        if (progress.phase() == CraftingCalculationProgressPhase.FAILED) {
            return 0xFFFF5555;
        }
        if (progress.phase() == CraftingCalculationProgressPhase.CANCELLED) {
            return 0xFF777777;
        }
        return 0xFF55FF55;
    }
}
