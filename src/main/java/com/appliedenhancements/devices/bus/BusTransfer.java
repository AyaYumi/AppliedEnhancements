package com.appliedenhancements.devices.bus;

import appeng.api.behaviors.GenericInternalInventory;
import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.storage.MEStorage;
import net.minecraft.core.Direction;

final class BusTransfer {
    private BusTransfer() {
    }

    static <T> T capability(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos, Direction face,
            net.minecraftforge.common.capabilities.Capability<T> capability) {
        var target = level.hasChunkAt(pos) ? level.getBlockEntity(pos) : null;
        return target == null ? null : target.getCapability(capability, face).orElse(null);
    }

    static long bounded(long result, long requested) {
        return Math.min(Math.max(0, result), requested);
    }

    static long insert(MEStorage inventory, AEKey what, long amount, Actionable mode, IActionSource source) {
        return amount > 0 ? bounded(inventory.insert(what, amount, mode, source), amount) : 0;
    }

    static long insert(GenericInternalInventory inventory, AEKey what, long amount, Actionable mode) {
        if (amount <= 0 || !inventory.canInsert()) {
            return 0;
        }

        long remaining = amount;
        for (int slot = 0, slots = inventory.size(); slot < slots && remaining > 0; slot++) {
            remaining -= insert(inventory, slot, what, remaining, mode);
        }
        return amount - remaining;
    }

    static long insert(GenericInternalInventory inventory, int slot, AEKey what, long amount, Actionable mode) {
        long request = insertionLimit(inventory, slot, what, amount);
        return request > 0 ? bounded(inventory.insert(slot, what, request, mode), request) : 0;
    }

    static long deliver(GenericInternalInventory inventory, BusTransferBuffer buffer, AEKey what, long amount,
            int preferredSlot) {
        long remaining = amount;
        if (preferredSlot >= 0) {
            remaining -= deliverToSlot(inventory, buffer, preferredSlot, what, remaining);
        }
        for (int slot = 0, slots = inventory.size(); slot < slots && remaining > 0 && buffer.available() > 0; slot++) {
            if (slot != preferredSlot) remaining -= deliverToSlot(inventory, buffer, slot, what, remaining);
        }
        return amount - remaining;
    }

    private static long deliverToSlot(GenericInternalInventory inventory, BusTransferBuffer buffer, int slot,
            AEKey what, long amount) {
        long request = insertionLimit(inventory, slot, what, Math.min(amount, buffer.available()));
        return buffer.deliver(request, count -> inventory.insert(slot, what, count, Actionable.MODULATE));
    }

    private static long insertionLimit(GenericInternalInventory inventory, int slot, AEKey what, long amount) {
        if (amount <= 0 || !inventory.canInsert()) return 0;
        var currentKey = inventory.getKey(slot);
        if (currentKey != null && !currentKey.equals(what)) {
            return 0;
        }

        // Some AE2 inventories implement insert as current + amount, then clamp to capacity.
        long current = Math.max(0, inventory.getAmount(slot));
        long capacity = inventory.getMaxAmount(what);
        return current < capacity ? Math.min(amount, capacity - current) : 0;
    }
}
