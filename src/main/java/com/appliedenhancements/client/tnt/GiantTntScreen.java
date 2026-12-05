package com.appliedenhancements.client.tnt;

import appeng.client.gui.style.BackgroundGenerator;
import net.minecraft.client.gui.components.Button;
import appeng.client.gui.widgets.Scrollbar;
import appeng.core.AppEng;
import com.appliedenhancements.tnt.GiantTnt;
import com.appliedenhancements.tnt.GiantTntMenu;
import com.mojang.math.Axis;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

public final class GiantTntScreen extends AbstractContainerScreen<GiantTntMenu> {
    private static final String PREFIX = "gui.appliedenhancements.giant_tnt.";
    private static final int MIN = GiantTntMenu.MIN_SIZE;
    private static final int MAX = GiantTntMenu.MAX_SIZE;
    private static final int TEXT = 0xff413f54;
    private static final int SLIDER_WIDTH = 128;
    private static final int SLIDER_HEIGHT = 16;
    private static final ResourceLocation TERMINAL = AppEng.makeId("textures/guis/terminal.png");

    private RangeSlider xSlider;
    private RangeSlider ySlider;
    private RangeSlider zSlider;

    public GiantTntScreen(GiantTntMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 176;
        imageHeight = 126;
    }

    @Override
    protected void init() {
        super.init();
        int x = xSlider == null ? menu.xSize() : xSlider.size();
        int y = ySlider == null ? menu.ySize() : ySlider.size();
        int z = zSlider == null ? menu.zSize() : zSlider.size();
        xSlider = addRenderableWidget(new RangeSlider("X", 37));
        ySlider = addRenderableWidget(new RangeSlider("Y", 59));
        zSlider = addRenderableWidget(new RangeSlider("Z", 81));
        xSlider.setSize(x);
        ySlider.setSize(y);
        zSlider.setSize(z);
        addRenderableWidget(Button.builder(previewLabel(), button -> {
            int action = menu.previewEnabled() ? 0 : 1;
            menu.clickMenuButton(minecraft.player, action);
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, action);
            button.setMessage(previewLabel());
        }).bounds(leftPos + 42, topPos + 102, 92, 16).build());
    }

    private Component previewLabel() {
        return Component.translatable(PREFIX + (menu.previewEnabled() ? "hide_preview" : "preview"));
    }

    BoundingBox draftBounds() {
        return GiantTnt.blastBounds(minecraft.level, menu.center(), xSlider.size(), ySlider.size(), zSlider.size());
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (button == 0 && isDragging() && getFocused() instanceof RangeSlider slider) {
            return slider.mouseDragged(mouseX, mouseY, button, dragX, dragY);
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public void onClose() {
        saveSize();
        super.onClose();
    }

    @Override
    public void removed() {
        // Replacing the screen can skip onClose. A normal close has already switched to the inventory menu.
        if (minecraft.player != null && minecraft.player.containerMenu == menu) saveSize();
        super.removed();
    }

    private void saveSize() {
        minecraft.gameMode.handleInventoryButtonClick(menu.containerId,
                GiantTntMenu.packSize(xSlider.size(), ySlider.size(), zSlider.size()));
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        BackgroundGenerator.draw(imageWidth, imageHeight, graphics, leftPos, topPos);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawString(font, title, 8, 8, TEXT, false);
        graphics.drawString(font, Component.translatable(PREFIX + "size"), 8, 22, TEXT, false);
    }

    private final class RangeSlider extends AbstractSliderButton {
        private final String axis;

        private RangeSlider(String axis, int top) {
            super(leftPos + 38, topPos + top, SLIDER_WIDTH, SLIDER_HEIGHT, Component.empty(), 0);
            this.axis = axis;
            updateMessage();
        }

        private int size() {
            return MIN + (int) Math.round(value * (MAX - MIN));
        }

        private void setSize(int size) {
            value = (Mth.clamp(size, MIN, MAX) - MIN) / (double) (MAX - MIN);
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.literal(axis + ": " + size()));
        }

        @Override
        protected void applyValue() {
            // The screen commits the three axes together when it closes.
        }

        @Override
        public void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            int x = getX();
            int y = getY();
            int width = getWidth();
            graphics.drawString(font, getMessage(), leftPos + 8, y + 4, TEXT, false);
            if (isFocused()) graphics.renderOutline(x - 4, y, width + 8, getHeight(), TEXT);

            // Turn the terminal's vertical rail and AE2's handle together for a horizontal control.
            var pose = graphics.pose();
            pose.pushPose();
            pose.translate(x, y + 11, 0);
            pose.mulPose(Axis.ZP.rotationDegrees(-90));
            graphics.blit(TERMINAL, 0, 0, 6, 3, 178, 17, 6, 3, 256, 256);
            graphics.blit(TERMINAL, 0, 3, 6, width - 4, 178, 20, 6, 1, 256, 256);
            graphics.blit(TERMINAL, 0, width - 1, 6, 1, 178, 70, 6, 1, 256, 256);
            var style = Scrollbar.DEFAULT;
            int handleWidth = style.handleWidth();
            int handleHeight = style.handleHeight();
            int center = 4 + (int) Math.round(value * (width - 8));
            (active ? style.enabledBlitter() : style.disabledBlitter())
                    .dest(3 - handleWidth / 2, center - handleHeight / 2).blit(graphics);
            pose.popPose();
        }
    }
}
