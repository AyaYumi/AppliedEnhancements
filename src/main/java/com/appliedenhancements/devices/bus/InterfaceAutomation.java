package com.appliedenhancements.devices.bus;

import java.util.Arrays;
import java.util.function.BiPredicate;

import appeng.api.behaviors.GenericInternalInventory;
import appeng.api.networking.IGrid;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.util.Platform;
import com.appliedenhancements.devices.TransferSettings;
import com.appliedenhancements.devices.interfaceblock.EnhancedInterfaceBlockEntity;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;

public final class InterfaceAutomation {
    private static final Direction[] SIDES = Direction.values();
    private static final String SLOT_OUTPUTS = "appliedenhancements:slot_output_faces";
    private final EnhancedInterfaceBlockEntity owner;
    private final IActionSource source;
    private final BusTransferBuffer pending;
    private final AdjacentTransfers[] neighbors = new AdjacentTransfers[SIDES.length];
    private final byte[] slotOutputs;
    private final AEKey[] outputKeys;
    private int outputFaces;
    private long inputDue, outputDue, recoveryDue;
    private int inputFace, outputFace, outputSlot;
    private int active;
    private TransferSettings settings = TransferSettings.DEFAULT;

    public InterfaceAutomation(EnhancedInterfaceBlockEntity owner, IActionSource source, int slots) {
        this.owner = owner;
        this.source = source;
        pending = new BusTransferBuffer(() -> owner, owner::saveChanges);
        slotOutputs = new byte[slots];
        outputKeys = new AEKey[slots];
    }

    public TransferSettings settings() { return settings; }
    public int active() { return active; }
    public int outputFaces() { return outputFaces; }
    public int outputFaces(int slot) { return slotOutputs[slot]; }

    public void setOutputFaces(int slot, int faces) {
        slotOutputs[slot] = (byte) faces;
        outputKeys[slot] = faces == 0 ? null : owner.getConfig().getKey(slot);
        updateOutputFaces();
        outputDue = 0;
        owner.saveChanges();
        owner.getMainNode().ifPresent((grid, node) -> grid.getTickManager().alertDevice(node));
    }

    public void clearChangedOutputs() {
        for (int slot = 0; slot < slotOutputs.length; slot++) {
            if (outputKeys[slot] != null && !outputKeys[slot].equals(owner.getConfig().getKey(slot))) {
                slotOutputs[slot] = 0;
                outputKeys[slot] = null;
            }
        }
        updateOutputFaces();
    }

    private void updateOutputFaces() {
        outputFaces = 0;
        for (byte faces : slotOutputs) outputFaces |= faces;
        if (outputFaces == 0) active &= ~2;
    }

    public void configure(TransferSettings settings) {
        this.settings = settings;
        inputDue = outputDue = recoveryDue = 0;
        active = 0;
    }

    public boolean hasWork() {
        return settings.inputs() != 0 || outputFaces != 0 || pending.available() > 0;
    }

    public int tick(ServerLevel level, IGrid grid, GenericInternalInventory stock, BiPredicate<Integer, AEKey> configured) {
        long now = level.getGameTime();
        if (pending.hasStack()) {
            active = 0;
            if (pending.available() <= 0) return Integer.MAX_VALUE;
            if (now >= recoveryDue) {
                pending.flushToNetwork(grid.getStorageService().getInventory(), source, Long.MAX_VALUE);
                recoveryDue = now + settings.inputProbe();
            }
            if (pending.hasStack()) return (int) Math.max(1, recoveryDue - now);
        }
        long next = now + Integer.MAX_VALUE;
        if (settings.inputs() != 0) {
            if (now >= inputDue) {
                boolean moved = transfer(true, level, grid, stock, configured);
                active = (active & 2) | (moved ? 1 : 0);
                inputDue = now + (moved ? settings.inputWork() : settings.inputProbe());
            }
            next = Math.min(next, inputDue);
        }
        if (!pending.hasStack() && outputFaces != 0) {
            if (now >= outputDue) {
                boolean moved = transfer(false, level, grid, stock, configured);
                active = (active & 1) | (moved ? 2 : 0);
                outputDue = now + (moved ? settings.outputWork() : settings.outputProbe());
            }
            next = Math.min(next, outputDue);
        }
        if (pending.available() > 0) next = Math.min(next, now + settings.inputProbe());
        return (int) Math.max(1, next - now);
    }

    private boolean transfer(boolean input, ServerLevel level, IGrid grid, GenericInternalInventory stock,
            BiPredicate<Integer, AEKey> configured) {
        int start = input ? inputFace : outputFace;
        int faces = input ? settings.inputs() : outputFaces;
        var orientation = owner.getOrientation();
        for (int step = 0; step < SIDES.length; step++) {
            int index = (start + step) % SIDES.length;
            if ((faces & (1 << index)) == 0) continue;
            var side = orientation.rotate(SIDES[index]);
            var pos = owner.getBlockPos().relative(side);
            if (!Platform.areBlockEntitiesTicking(level, pos)) continue;
            var neighbor = neighbors[side.ordinal()];
            if (neighbor == null) {
                neighbors[side.ordinal()] = neighbor = new AdjacentTransfers(level, owner.getBlockPos(), side, source, pending);
            }
            boolean moved = input
                    ? neighbor.pull(grid.getStorageService().getInventory(), Long.MAX_VALUE, 1, type -> true, key -> true)
                    : eject(neighbor, stock, configured, 1 << index);
            if (moved || pending.hasStack()) {
                if (input) inputFace = (index + 1) % SIDES.length;
                else outputFace = (index + 1) % SIDES.length;
                return moved;
            }
        }
        return false;
    }

    private boolean eject(AdjacentTransfers neighbor, GenericInternalInventory stock, BiPredicate<Integer, AEKey> configured,
            int faceBit) {
        for (int step = 0; step < stock.size(); step++) {
            int slot = (outputSlot + step) % stock.size();
            if ((slotOutputs[slot] & faceBit) == 0) continue;
            var stack = stock.getStack(slot);
            if (stack != null && configured.test(slot, stack.what())) {
                long moved = neighbor.eject(stock, slot, stack.what(), stack.amount());
                if (moved > 0 || pending.hasStack()) {
                    outputSlot = (slot + 1) % stock.size();
                    return moved > 0;
                }
            }
        }
        return false;
    }

    public void write(CompoundTag tag, HolderLookup.Provider registries) {
        settings.write(tag);
        if (outputFaces != 0) tag.putByteArray(SLOT_OUTPUTS, Arrays.copyOf(slotOutputs, slotOutputs.length));
        else tag.remove(SLOT_OUTPUTS);
        pending.write(tag, registries);
    }

    public void read(CompoundTag tag, HolderLookup.Provider registries) {
        configure(TransferSettings.read(tag));
        byte[] saved = tag.getByteArray(SLOT_OUTPUTS);
        int legacy = TransferSettings.legacyEjectFaces(tag);
        for (int slot = 0; slot < slotOutputs.length; slot++) {
            var key = owner.getConfig().getKey(slot);
            int faces = slot < saved.length ? saved[slot] & 63 : legacy;
            slotOutputs[slot] = (byte) (key == null ? 0 : faces);
            outputKeys[slot] = faces != 0 ? key : null;
        }
        updateOutputFaces();
        pending.read(tag, registries);
    }
}
