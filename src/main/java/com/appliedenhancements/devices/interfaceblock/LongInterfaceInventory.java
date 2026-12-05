package com.appliedenhancements.devices.interfaceblock;

import java.util.Objects;

import org.jetbrains.annotations.Nullable;

import net.minecraft.nbt.ListTag;
import net.minecraft.world.item.ItemStack;

import appeng.api.config.Actionable;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import java.util.function.BiPredicate;
import appeng.util.ConfigInventory;
import appeng.util.ConfigMenuInventory;

import com.appliedenhancements.Config;

final class LongInterfaceInventory extends ConfigInventory {
    static final int SLOTS = 18;

    private final BiPredicate<Integer, AEKey> slotFilter;

    LongInterfaceInventory(Mode mode, @Nullable BiPredicate<Integer, AEKey> filter, Runnable onChange) {
        super(null, mode, SLOTS, onChange, true);
        slotFilter = filter;
    }

    static long slotLimit() {
        return Config.SPEC.isLoaded() ? Config.ENHANCED_INTERFACE_SLOT_LIMIT.get()
                : Config.ENHANCED_INTERFACE_SLOT_LIMIT.getDefault();
    }

    @Override
    public long getCapacity(AEKeyType type) {
        return slotLimit();
    }

    @Override
    public void setStack(int slot, @Nullable GenericStack stack) {
        if (stack != null) {
            if (!isAllowed(stack.what())) {
                return;
            }
            if (stack.amount() <= 0) {
                stack = mode == Mode.CONFIG_STACKS && stacks[slot] == null ? new GenericStack(stack.what(), 1) : null;
            }
        }

        // A lowered ceiling must limit insertion, not truncate an existing slot during a partial extraction or sync.
        if (!Objects.equals(stacks[slot], stack)) {
            stacks[slot] = stack;
            onChange();
        }
    }

    @Override
    public long insert(int slot, AEKey what, long amount, Actionable action) {
        return insert(slot, what, amount, action, slotLimit());
    }

    long insert(int slot, AEKey what, long amount, Actionable action, long limit) {
        if (amount <= 0 || slotFilter != null && !slotFilter.test(slot, what)) {
            return 0;
        }
        var current = getStack(slot);
        if (current != null && !what.matches(current)) {
            return 0;
        }
        long stored = GenericStack.getStackSizeOrZero(current);
        long inserted = Math.min(amount, limit - stored);
        if (inserted <= 0) {
            return 0;
        }
        if (action == Actionable.MODULATE) {
            setStack(slot, new GenericStack(what, stored + inserted));
        }
        return inserted;
    }

    @Override
    public void readFromTag(ListTag tag) {
        beginBatch();
        try {
            super.readFromTag(tag);
            for (int slot = 0; slot < size(); slot++) {
                if (stacks[slot] != null && stacks[slot].amount() <= 0) {
                    setStack(slot, null);
                }
            }
        } finally {
            endBatch();
        }
    }

    @Override
    public void getAvailableStacks(KeyCounter out) {
        for (var stack : stacks) {
            if (stack != null) {
                long previous = out.get(stack.what());
                out.set(stack.what(), previous > Long.MAX_VALUE - stack.amount() ? Long.MAX_VALUE
                        : previous + stack.amount());
            }
        }
    }

    @Override
    public ConfigMenuInventory createMenuWrapper() {
        return new ConfigMenuInventory(this) {
            @Override
            public boolean isItemValid(int slot, ItemStack stack) {
                if (stack.isEmpty()) return true;
                var converted = convertToSuitableStack(stack);
                return converted != null && (slotFilter == null || slotFilter.test(slot, converted.what()));
            }

            @Override
            public @Nullable GenericStack convertToSuitableStack(ItemStack stack) {
                var wrapped = GenericStack.unwrapItemStack(stack);
                if (wrapped != null) {
                    return isAllowed(wrapped.what()) ? wrapped : null;
                }
                return super.convertToSuitableStack(stack);
            }

            @Override
            public ItemStack extractItem(int slot, int amount, boolean simulate) {
                if (amount > 0 && getKey(slot) instanceof AEItemKey item) {
                    int extracted = (int) extract(slot, item, Math.min(amount, item.getMaxStackSize()),
                            Actionable.ofSimulate(simulate));
                    return item.toStack(extracted);
                }
                return ItemStack.EMPTY;
            }
        };
    }
}
