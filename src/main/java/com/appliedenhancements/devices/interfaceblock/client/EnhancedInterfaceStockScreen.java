package com.appliedenhancements.devices.interfaceblock.client;

import java.util.List;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

import appeng.client.gui.AEBaseScreen;
import appeng.client.gui.implementations.AESubScreen;
import appeng.client.gui.style.PaletteColor;
import appeng.client.gui.style.BackgroundGenerator;
import appeng.client.gui.style.ScreenStyle;
import appeng.client.gui.widgets.ConfirmableTextField;
import appeng.core.localization.GuiText;
import appeng.menu.SlotSemantics;

import com.appliedenhancements.devices.interfaceblock.EnhancedInterfaceStockMenu;
import com.appliedenhancements.devices.client.InterfaceFaceButton;

public final class EnhancedInterfaceStockScreen extends AEBaseScreen<EnhancedInterfaceStockMenu> {
    private final ConfirmableTextField amount;
    private final Button save;
    private final int textColor;
    private final int errorColor;
    private long lastMaximum = -1;
    private boolean initialized;

    public EnhancedInterfaceStockScreen(EnhancedInterfaceStockMenu menu, Inventory inventory, Component title,
            ScreenStyle style) {
        super(menu, inventory, title, style);
        textColor = style.getColor(PaletteColor.TEXTFIELD_TEXT).toARGB();
        errorColor = style.getColor(PaletteColor.TEXTFIELD_ERROR).toARGB();
        amount = new ConfirmableTextField(style, font, 0, 0, 0, font.lineHeight);
        amount.setBordered(false);
        amount.setMaxLength(32);
        amount.setEditable(false);
        amount.setOnConfirm(this::confirm);
        amount.setResponder(this::validateAmount);
        widgets.add("amountToStockInput", amount);
        save = widgets.addButton("save", GuiText.Set.text(), this::confirm);
        save.active = false;
        AESubScreen.addBackButton(menu, "back", widgets);
    }

    @Override
    protected void init() {
        super.init();
        InterfaceFaceButton.addGrid(leftPos + (imageWidth - InterfaceFaceButton.GRID_WIDTH) / 2, topPos + 59,
                menu.getHost(), false, () -> menu.ejectFaces, menu::setEjectFace, this::addRenderableWidget);
        setInitialFocus(amount);
    }

    @Override
    public void drawBG(GuiGraphics graphics, int x, int y, int mouseX, int mouseY, float partialTick) {
        BackgroundGenerator.draw(imageWidth, imageHeight, graphics, x, y);
        var slot = menu.getSlots(SlotSemantics.MACHINE_OUTPUT).getFirst();
        style.getBackground().copy().src(22, 52, 18, 18).dest(x + slot.x - 1, y + slot.y - 1).blit(graphics);
    }

    @Override
    protected void updateBeforeRender() {
        super.updateBeforeRender();
        long maximum = menu.getMaximumAmount();
        if (!initialized && menu.getInitialAmount() >= 0 && maximum >= 1) {
            initialized = true;
            lastMaximum = maximum;
            amount.setEditable(true);
            amount.setValue(Long.toString(menu.getInitialAmount()));
            amount.selectAll();
        } else if (initialized && lastMaximum != maximum) {
            lastMaximum = maximum;
            validateAmount(amount.getValue());
        }
    }

    private void validateAmount(String text) {
        Component error;
        try {
            long value = Long.parseLong(text);
            error = value < 0 ? GuiText.NumberLessThanMinValue.text(0)
                    : value > lastMaximum ? GuiText.NumberGreaterThanMaxValue.text(lastMaximum) : null;
        } catch (NumberFormatException e) {
            error = GuiText.NumberNonInteger.text();
        }
        save.active = initialized && error == null;
        amount.setTextColor(error == null ? textColor : errorColor);
        amount.setTooltipMessage(List.of(error == null ? Component.literal(text) : error));
    }

    private void confirm() {
        if (save.active) {
            menu.confirm(amount.getValue());
        }
    }
}
