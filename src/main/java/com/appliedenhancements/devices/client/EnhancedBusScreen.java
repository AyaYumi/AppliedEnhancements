package com.appliedenhancements.devices.client;

import appeng.client.gui.implementations.IOBusScreen;
import appeng.client.gui.style.ScreenStyle;
import appeng.menu.implementations.IOBusMenu;
import com.appliedenhancements.devices.TransferMenu;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

public final class EnhancedBusScreen extends IOBusScreen {
    public EnhancedBusScreen(IOBusMenu menu, Inventory inventory, Component title, ScreenStyle style) {
        super(menu, inventory, title, style);
        setTextContent(TEXT_ID_DIALOG_TITLE, getGuiDisplayName(menu.getHost().getName()));
        var transferMenu = (TransferMenu) menu;
        addToLeftToolbar(TransferButtons.panel(transferMenu, TransferPanel.Page.SPEED));
        addToLeftToolbar(TransferButtons.panel(transferMenu, TransferPanel.Page.AMOUNT));
    }
}
