package com.appliedenhancements.devices.interfaceblock;

import org.jetbrains.annotations.Nullable;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;

import appeng.api.config.Actionable;
import appeng.api.stacks.AEItemKey;
import appeng.menu.SlotSemantics;
import appeng.menu.implementations.InterfaceMenu;
import appeng.menu.implementations.MenuTypeBuilder;

import com.appliedenhancements.AppliedEnhancements;

public final class EnhancedInterfaceMenu extends InterfaceMenu {
    public static final MenuType<EnhancedInterfaceMenu> TYPE = MenuTypeBuilder
            .create(EnhancedInterfaceMenu::new, EnhancedInterfaceBlockEntity.class)
            .buildUnregistered(AppliedEnhancements.id("enhanced_interface"));

    private EnhancedInterfaceMenu(MenuType<EnhancedInterfaceMenu> type, int id, Inventory inventory,
            EnhancedInterfaceBlockEntity host) {
        super(type, id, inventory, host);
    }

    @Override
    public void openSetAmountMenu(int configSlot) {
        if (isClientSide()) {
            super.openSetAmountMenu(configSlot);
            return;
        }
        var config = getHost().getConfig();
        if (configSlot >= 0 && configSlot < config.size()) {
            var request = config.getStack(configSlot);
            if (request != null) {
                EnhancedInterfaceStockMenu.open((ServerPlayer) getPlayer(), getLocator(), configSlot, request);
            }
        }
    }

    @Override
    public void clicked(int slotId, int button, ClickType clickType, Player player) {
        var item = oversizedItem(slotId);
        if (item != null) {
            switch (clickType) {
                case QUICK_MOVE -> {
                    quickMoveStack(player, slotId);
                    return;
                }
                case PICKUP -> {
                    if (!isClientSide() && (button == 0 || button == 1)) {
                        var storage = getHost().getStorage();
                        int slot = getSlot(slotId).getSlotIndex();
                        var carried = getCarried();
                        if (carried.isEmpty()) {
                            int amount = button == 0 ? item.getMaxStackSize() : (item.getMaxStackSize() + 1) / 2;
                            int extracted = (int) storage.extract(slot, item, amount, Actionable.MODULATE);
                            setCarried(item.toStack(extracted));
                        } else if (item.matches(carried)) {
                            int amount = button == 0 ? carried.getCount() : 1;
                            carried.shrink((int) storage.insert(slot, item, amount, Actionable.MODULATE));
                        }
                    }
                    return;
                }
                case THROW -> {
                    if (!isClientSide() && getCarried().isEmpty()) {
                        int amount = button == 0 ? 1 : item.getMaxStackSize();
                        int extracted = (int) getHost().getStorage().extract(getSlot(slotId).getSlotIndex(), item,
                                amount, Actionable.MODULATE);
                        player.drop(item.toStack(extracted), true);
                    }
                    return;
                }
                case CLONE -> {
                    return; // The visual GenericStack wrapper must not enter the player's inventory.
                }
                default -> {
                }
            }
        }
        super.clicked(slotId, button, clickType, player);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slotId) {
        var item = oversizedItem(slotId);
        if (item == null) {
            return super.quickMoveStack(player, slotId);
        }
        if (!isClientSide()) {
            int offered = item.getMaxStackSize();
            var stack = item.toStack(offered);
            int firstPlayerSlot = getSlots(SlotSemantics.PLAYER_HOTBAR).getFirst().index;
            int endPlayerSlot = getSlots(SlotSemantics.PLAYER_INVENTORY).getLast().index + 1;
            if (moveItemStackTo(stack, firstPlayerSlot, endPlayerSlot, true)) {
                getHost().getStorage().extract(getSlot(slotId).getSlotIndex(), item, offered - stack.getCount(),
                        Actionable.MODULATE);
            }
        }
        return ItemStack.EMPTY;
    }

    private @Nullable AEItemKey oversizedItem(int slotId) {
        if (slotId >= 0 && slotId < slots.size()) {
            var slot = getSlot(slotId);
            if (getSlotSemantic(slot) == SlotSemantics.STORAGE) {
                var stock = getHost().getStorage().getStack(slot.getSlotIndex());
                if (stock != null && stock.what() instanceof AEItemKey item && stock.amount() > item.getMaxStackSize()) {
                    return item;
                }
            }
        }
        return null;
    }
}
