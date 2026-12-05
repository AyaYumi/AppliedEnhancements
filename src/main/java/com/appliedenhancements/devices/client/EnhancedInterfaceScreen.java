package com.appliedenhancements.devices.client;

import java.util.List;

import appeng.client.gui.implementations.InterfaceScreen;
import appeng.client.gui.style.BackgroundGenerator;
import appeng.client.gui.style.ScreenStyle;
import appeng.menu.SlotSemantics;
import com.appliedenhancements.devices.EnhancedDevices;
import com.appliedenhancements.devices.interfaceblock.EnhancedInterfaceMenu;
import com.appliedenhancements.mixin.SlotPositionAccessor;
import com.appliedenhancements.mixin.WidgetContainerAccessor;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

public final class EnhancedInterfaceScreen extends InterfaceScreen<EnhancedInterfaceMenu> {
    public EnhancedInterfaceScreen(EnhancedInterfaceMenu menu, Inventory inventory, Component title, ScreenStyle style) {
        super(menu, inventory, title, style);
        setTextContent(TEXT_ID_DIALOG_TITLE, getGuiDisplayName(EnhancedDevices.INTERFACE.get().getName()));
        addToLeftToolbar(TransferButtons.panel(menu, TransferPanel.Page.EXTRACT));
        addToLeftToolbar(TransferButtons.panel(menu, TransferPanel.Page.SPEED));
        setTextHidden("interface_stored_items", true);
        var controls = ((WidgetContainerAccessor) widgets).appliedenhancements$getWidgets();
        var gearTitle = TransferButtons.label("slot_settings");
        for (int i = 1; i <= menu.getSlots(SlotSemantics.CONFIG).size(); i++) {
            controls.get("amtButton" + i).setMessage(gearTitle);
        }
    }

    @Override
    protected void init() {
        super.init();
        for (var semantic : List.of(SlotSemantics.CONFIG, SlotSemantics.STORAGE)) {
            var slots = menu.getSlots(semantic);
            for (int i = 9; i < slots.size(); i++) {
                ((SlotPositionAccessor) slots.get(i)).appliedenhancements$setSlotY(slots.get(i - 9).y + 54);
            }
        }
    }

    @Override
    public void drawBG(GuiGraphics graphics, int x, int y, int mouseX, int mouseY, float partialTick) {
        BackgroundGenerator.draw(imageWidth, imageHeight, graphics, x, y);
        var sheet = style.getBackground().copy();
        for (int row = 0; row < 2; row++) {
            var slot = menu.getSlots(SlotSemantics.CONFIG).get(9 * row);
            sheet.src(7, 52, 162, 36).dest(x + slot.x - 1, y + slot.y - 1).blit(graphics);
        }
        sheet.src(7, 122, 162, 76).dest(x + 7, y + imageHeight - 85).blit(graphics);
    }
}
