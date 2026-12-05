package com.appliedenhancements.devices.interfaceblock;

import org.jetbrains.annotations.Nullable;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.menu.AEBaseMenu;
import appeng.menu.ISubMenu;
import appeng.menu.MenuOpener;
import appeng.menu.SlotSemantics;
import appeng.menu.guisync.GuiSync;
import appeng.menu.implementations.MenuTypeBuilder;
import com.appliedenhancements.devices.DeviceMenuRegistration;
import appeng.menu.locator.MenuLocator;
import appeng.menu.slot.InaccessibleSlot;
import appeng.util.inv.AppEngInternalInventory;

import com.appliedenhancements.AppliedEnhancements;
import com.appliedenhancements.devices.TransferSettings.FaceEdit;

public final class EnhancedInterfaceStockMenu extends AEBaseMenu implements ISubMenu {
    public static final MenuType<EnhancedInterfaceStockMenu> TYPE = DeviceMenuRegistration.build(MenuTypeBuilder
            .create(EnhancedInterfaceStockMenu::new, EnhancedInterfaceBlockEntity.class),
            AppliedEnhancements.id("enhanced_interface_stock_amount"));

    private static final String SET_AMOUNT = "setStockAmount";
    private final EnhancedInterfaceBlockEntity host;
    private final Slot stockIcon;
    private int configSlot;
    private @Nullable AEKey expectedKey;

    @GuiSync(1)
    private long initialAmount = -1;
    @GuiSync(2)
    private long maximumAmount = -1;
    @GuiSync(3)
    public int ejectFaces = -1;

    private EnhancedInterfaceStockMenu(MenuType<EnhancedInterfaceStockMenu> type, int id, Inventory inventory,
            EnhancedInterfaceBlockEntity host) {
        super(type, id, inventory, host);
        this.host = host;
        this.stockIcon = addSlot(new InaccessibleSlot(new AppEngInternalInventory(1), 0), SlotSemantics.MACHINE_OUTPUT);
        registerClientAction(SET_AMOUNT, String.class, this::confirm);
        registerClientAction("setEjectFace", FaceEdit.class, this::setEjectFace);
    }

    static void open(ServerPlayer player, MenuLocator locator, int slot, GenericStack request) {
        if (MenuOpener.open(TYPE, player, locator) && player.containerMenu instanceof EnhancedInterfaceStockMenu menu) {
            menu.configSlot = slot;
            menu.expectedKey = request.what();
            menu.initialAmount = request.amount();
            menu.stockIcon.set(request.what().wrapForDisplayOrFilter());
            menu.broadcastChanges();
        }
    }

    @Override
    public EnhancedInterfaceBlockEntity getHost() {
        return host;
    }

    @Override
    public void broadcastChanges() {
        if (isServerSide()) {
            maximumAmount = LongInterfaceInventory.slotLimit();
            ejectFaces = slotMatches() ? host.getInterfaceLogic().automation.outputFaces(configSlot) : -1;
        }
        super.broadcastChanges();
    }

    public long getInitialAmount() {
        return initialAmount;
    }

    public long getMaximumAmount() {
        return maximumAmount;
    }

    private boolean slotMatches() {
        return expectedKey != null && expectedKey.equals(host.getConfig().getKey(configSlot));
    }

    public void setEjectFace(FaceEdit edit) {
        if (isClientSide()) {
            if (ejectFaces >= 0) {
                ejectFaces = edit.apply(ejectFaces);
                sendClientAction("setEjectFace", edit);
            }
        } else if (stillValid(getPlayer()) && slotMatches()) {
            var automation = host.getInterfaceLogic().automation;
            int faces = automation.outputFaces(configSlot);
            int changed = edit.apply(faces);
            if (changed != faces) automation.setOutputFaces(configSlot, changed);
        }
    }

    public void confirm(String text) {
        if (isClientSide()) {
            sendClientAction(SET_AMOUNT, text);
            return;
        }
        var config = host.getConfig();
        if (!stillValid(getPlayer())) return;
        if (!slotMatches()) {
            host.returnToMainMenu(getPlayer(), this);
            return;
        }
        long amount;
        try {
            amount = Long.parseLong(text);
        } catch (NumberFormatException ignored) {
            return;
        }
        if (amount < 0 || amount > LongInterfaceInventory.slotLimit()) {
            return;
        }
        config.setStack(configSlot, amount == 0 ? null : new GenericStack(expectedKey, amount));
        host.returnToMainMenu(getPlayer(), this);
    }
}
