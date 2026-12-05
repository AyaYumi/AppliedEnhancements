package com.appliedenhancements.devices;

import appeng.menu.guisync.GuiSync;
import appeng.menu.implementations.IOBusMenu;
import appeng.menu.implementations.MenuTypeBuilder;
import appeng.parts.automation.IOBusPart;
import com.appliedenhancements.AppliedEnhancements;
import com.appliedenhancements.devices.bus.EnhancedExportBusPart;
import com.appliedenhancements.devices.bus.EnhancedImportBusPart;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;

public final class EnhancedBusMenu extends IOBusMenu implements TransferMenu {
    public static final MenuType<IOBusMenu> IMPORT_TYPE = DeviceMenuRegistration.build(MenuTypeBuilder
            .<IOBusMenu, EnhancedImportBusPart>create(EnhancedBusMenu::new, EnhancedImportBusPart.class),
            AppliedEnhancements.id("enhanced_import_bus"));
    public static final MenuType<IOBusMenu> EXPORT_TYPE = DeviceMenuRegistration.build(MenuTypeBuilder
            .<IOBusMenu, EnhancedExportBusPart>create(EnhancedBusMenu::new, EnhancedExportBusPart.class),
            AppliedEnhancements.id("enhanced_export_bus"));

    private EnhancedBusMenu(MenuType<?> type, int id, Inventory inventory, IOBusPart host) {
        super(type, id, inventory, host);
        transferValues = ((TransferHost) host).transferSettings();
        activity = ((TransferHost) host).activeTransfers();
        registerClientAction("editTransfer", TransferSettings.Edit.class, this::editTransfer);
    }

    @GuiSync(120) public TransferSettings transferValues = TransferSettings.DEFAULT;
    @GuiSync(121) public int activity;

    @Override
    public TransferSettings transferValues() { return transferValues; }
    @Override
    public TransferSettings.Kind kind() { return ((TransferHost) getHost()).transferKind(); }
    @Override
    public int activity() { return activity; }

    @Override
    public void editTransfer(TransferSettings.Edit edit) {
        if (isClientSide()) {
            transferValues = transferValues.with(edit, kind());
            sendClientAction("editTransfer", edit);
        } else if (stillValid(getPlayer())) {
            var host = (TransferHost) getHost();
            var updated = host.transferSettings().with(edit, kind());
            if (!updated.equals(host.transferSettings())) host.setTransferSettings(updated);
        }
    }

    @Override
    public void broadcastChanges() {
        if (isServerSide()) {
            var host = (TransferHost) getHost();
            transferValues = host.transferSettings();
            activity = host.activeTransfers();
        }
        super.broadcastChanges();
    }
}
