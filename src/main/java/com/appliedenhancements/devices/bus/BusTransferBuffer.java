package com.appliedenhancements.devices.bus;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.storage.MEStorage;
import appeng.parts.automation.IOBusPart;
import appeng.util.SettingsFrom;
import com.appliedenhancements.runtime.AelisPlanningLog;
import java.util.function.Function;
import net.minecraft.world.level.block.entity.BlockEntity;
import java.util.function.LongUnaryOperator;
import java.util.function.Supplier;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.component.CustomData;
import org.jetbrains.annotations.Nullable;

/** Holds the unreturned remainder of one transfer; no new transfer starts until it is delivered. */
final class BusTransferBuffer {
    private static final String TAG = "appliedenhancements:pending_transfer";
    private static final String UNCONFIRMED = "appliedenhancements:unconfirmed_transfer";
    private static final String STAGE = "appliedenhancements:unconfirmed_stage";
    private final Supplier<BlockEntity> owner;
    private final Runnable save;
    private @Nullable GenericStack pending;
    private long unconfirmed;
    private String stage = "";

    BusTransferBuffer(IOBusPart bus) {
        this(bus::getBlockEntity, () -> bus.getHost().markForSave());
    }

    BusTransferBuffer(Supplier<BlockEntity> owner, Runnable save) {
        this.owner = owner;
        this.save = save;
    }

    boolean hasStack() {
        return pending != null;
    }

    long available() {
        return pending == null || unconfirmed != 0 ? 0 : pending.amount();
    }

    <T> @Nullable T extract(AEKey key, long limit, Supplier<T> operation, Function<T, GenericStack> result) {
        pending = new GenericStack(key, limit);
        unconfirmed = limit;
        stage = "extract";
        save.run();
        T extracted;
        try {
            extracted = operation.get();
        } catch (RuntimeException | LinkageError failure) {
            logUnconfirmed(failure);
            return null;
        }
        pending = result.apply(extracted);
        unconfirmed = 0;
        stage = "";
        save.run();
        return extracted;
    }

    void quarantineUnexpectedKey() {
        if (pending != null && unconfirmed == 0) {
            unconfirmed = pending.amount();
            stage = "unexpected_key";
            save.run();
            logUnconfirmed(null);
        }
    }

    private void logUnconfirmed(@Nullable Throwable failure) {
        var block = owner.get();
        var level = block.getLevel();
        AelisPlanningLog.warn(
                "Enhanced device at {} {} has {} x {}, {} attempt of {} requires reconciliation",
                level.dimension().location(), block.getBlockPos(),
                pending.amount(), pending.what(), stage, unconfirmed, failure);
    }

    /**
     * Record custody before calling a third-party inventory. When a call throws, it may already
     * have accepted some of the input. Preserve the unresolved attempt but never replay it.
     */
    long deliver(long limit, LongUnaryOperator insert) {
        long attempt = Math.min(limit, available());
        if (attempt <= 0) return 0;
        var stack = pending;
        unconfirmed = attempt;
        stage = "insert";
        save.run();
        long inserted;
        try {
            inserted = BusTransfer.bounded(insert.applyAsLong(attempt), attempt);
        } catch (RuntimeException | LinkageError failure) {
            logUnconfirmed(failure);
            return 0;
        }
        pending = inserted == stack.amount() ? null : new GenericStack(stack.what(), stack.amount() - inserted);
        unconfirmed = 0;
        stage = "";
        save.run();
        return inserted;
    }

    boolean flushToNetwork(MEStorage network, IActionSource source, long limit) {
        var stack = pending;
        if (stack == null) return false;
        // For an import this is the destination; for an export this is a refund to the source.
        return deliver(limit, amount -> network.insert(stack.what(), amount, Actionable.MODULATE, source)) > 0;
    }

    void write(CompoundTag tag, HolderLookup.Provider registries) {
        if (pending != null) {
            tag.put(TAG, GenericStack.writeTag(registries, pending));
            if (unconfirmed > 0) {
                tag.putLong(UNCONFIRMED, unconfirmed);
                tag.putString(STAGE, stage);
            }
        }
    }

    void read(CompoundTag tag, HolderLookup.Provider registries) {
        var stack = GenericStack.readTag(registries, tag.getCompound(TAG));
        pending = stack != null && stack.amount() > 0 ? stack : null;
        unconfirmed = pending == null ? 0 : Math.clamp(tag.getLong(UNCONFIRMED), 0, pending.amount());
        stage = unconfirmed == 0 ? "" : tag.getString(STAGE);
    }

    void exportSettings(SettingsFrom mode, DataComponentMap.Builder builder) {
        if (mode == SettingsFrom.DISMANTLE_ITEM && hasStack()) {
            var tag = builder.build().getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
            write(tag, owner.get().getLevel().registryAccess());
            builder.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        }
    }

    void importSettings(SettingsFrom mode, DataComponentMap input) {
        if (mode == SettingsFrom.DISMANTLE_ITEM && !owner.get().getLevel().isClientSide()
                && input.get(DataComponents.CUSTOM_DATA) instanceof CustomData data) {
            read(data.copyTag(), owner.get().getLevel().registryAccess());
            if (hasStack()) save.run();
        }
    }
}
