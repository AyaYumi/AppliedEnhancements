package com.appliedenhancements.client.tnt;

import appeng.client.gui.style.BackgroundGenerator;
import appeng.client.gui.widgets.AE2Button;
import com.appliedenhancements.tnt.GiantTntMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;

public final class GiantTntScreen extends AbstractContainerScreen<GiantTntMenu> {
    private static final String PREFIX = "gui.appliedenhancements.giant_tnt.";
    private static final int MIN = GiantTntMenu.MIN_SIZE;
    private static final int MAX = GiantTntMenu.MAX_SIZE;
    private static final int TEXT = 0xff413f54;
    private static final int SLIDER_WIDTH = 132;
    private static final int SLIDER_HEIGHT = 16;

    private RangeSlider xSlider;
    private RangeSlider ySlider;
    private RangeSlider zSlider;
    private AE2Button save;
    private boolean ready;

    public GiantTntScreen(GiantTntMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 176;
        imageHeight = 126;
    }

    @Override
    protected void init() {
        super.init();
        int x = ready ? xSlider.size() : menu.xSize();
        int y = ready ? ySlider.size() : menu.ySize();
        int z = ready ? zSlider.size() : menu.zSize();
        xSlider = addRenderableWidget(new RangeSlider("X", 37));
        ySlider = addRenderableWidget(new RangeSlider("Y", 59));
        zSlider = addRenderableWidget(new RangeSlider("Z", 81));
        save = addRenderableWidget(new AE2Button(leftPos + 104, topPos + 102, 63, 16,
                Component.translatable(PREFIX + "save"), ignored -> {
                    minecraft.gameMode.handleInventoryButtonClick(menu.containerId,
                            GiantTntMenu.saveButton(xSlider.size(), ySlider.size(), zSlider.size()));
                    onClose();
                }));
        setRange(x, y, z);
    }

    @Override
    protected void containerTick() {
        if (!ready && menu.zSize() >= MIN) {
            setRange(menu.xSize(), menu.ySize(), menu.zSize());
        }
    }

    private void setRange(int x, int y, int z) {
        ready = z >= MIN;
        xSlider.setSize(x);
        ySlider.setSize(y);
        zSlider.setSize(z);
        xSlider.active = ySlider.active = zSlider.active = save.active = ready;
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
            super(leftPos + 35, topPos + top, SLIDER_WIDTH, SLIDER_HEIGHT, Component.empty(), 0);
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
            // Only the Save button commits the three axes together.
        }

        @Override
        public void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            int x = getX();
            int y = getY();
            int thumb = x + (int) Math.round(value * (SLIDER_WIDTH - 8));
            graphics.drawString(font, getMessage(), leftPos + 8, y + 4, TEXT, false);
            graphics.fill(x, y + 5, x + SLIDER_WIDTH, y + 11, 0xff878fa5);
            graphics.fill(x + 1, y + 6, x + SLIDER_WIDTH - 1, y + 10, 0xffdedfe3);
            graphics.fill(x + 1, y + 6, thumb + 4, y + 10, 0xfface9ff);
            graphics.fill(thumb, y + 1, thumb + 8, y + 15, TEXT);
            graphics.fill(thumb + 1, y + 2, thumb + 7, y + 14, isHoveredOrFocused() ? 0xfface9ff : 0xfff2f2f2);
        }
    }
}
