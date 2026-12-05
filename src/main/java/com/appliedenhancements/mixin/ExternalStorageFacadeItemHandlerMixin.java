package com.appliedenhancements.mixin;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.appliedenhancements.Config;
import com.appliedenhancements.storage.StorageBusSlotIndex;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import appeng.api.config.Actionable;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.items.IItemHandler;

/**
 * Reuses AE2's periodic external-inventory listing as positive slot hints.
 * Every candidate is revalidated, and incomplete lookups fall back to AE2's scan.
 */
@Mixin(targets = "appeng.me.storage.ExternalStorageFacade$ItemHandlerFacade", remap = false)
public abstract class ExternalStorageFacadeItemHandlerMixin {
    @Shadow
    @Final
    private IItemHandler handler;

    @Shadow
    private static int extractFromHandler(
            IItemHandler handler,
            int slot,
            AEItemKey itemKey,
            int maxExtract,
            Actionable actionable) {
        throw new AssertionError("Mixin shadow was not transformed");
    }

    /** AE2 15 may retry a slot after its item type changes; validate every retry. */
    @WrapOperation(method = "extractFromHandler", at = @At(value = "INVOKE",
            target = "Lappeng/me/storage/ExternalStorageFacade$ItemHandlerFacade;wrapHandlerExtract(Lnet/minecraftforge/items/IItemHandler;IIZ)I"))
    private static int appliedenhancements$recheckExtractionType(IItemHandler handler, int slot,
            int amount, boolean simulate, Operation<Integer> original, IItemHandler source,
            int sourceSlot, AEItemKey requested, int maxExtract, Actionable mode) {
        if ((Config.useStorageBusSlotIndex() || Config.useIoBusOptimization())
                && !requested.matches(handler.getStackInSlot(slot))) return 0;
        return original.call(handler, slot, amount, simulate);
    }

    @Unique
    private StorageBusSlotIndex<AEItemKey> appliedenhancements$slotIndex;

    @Unique
    private int appliedenhancements$lastObservedSlot = -1;

    @Unique
    private AEItemKey appliedenhancements$lastObservedKey;

    @Inject(method = "extractExternal", at = @At("RETURN"))
    private void appliedenhancements$invalidateIndexAfterExtraction(
            AEKey what, int amount, Actionable mode,
            CallbackInfoReturnable<Integer> callback) {
        if (mode == Actionable.MODULATE && callback.getReturnValue() > 0
                && appliedenhancements$slotIndex != null) {
            appliedenhancements$slotIndex.invalidate();
        }
    }

    @Inject(method = "insertExternal", at = @At("RETURN"))
    private void appliedenhancements$invalidateIndexAfterInsertion(
            AEKey what, int amount, Actionable mode,
            CallbackInfoReturnable<Integer> callback) {
        if (mode == Actionable.MODULATE && callback.getReturnValue() > 0
                && appliedenhancements$slotIndex != null) {
            appliedenhancements$slotIndex.invalidate();
        }
    }

    @Inject(method = "getStackInSlot", at = @At("RETURN"))
    private void appliedenhancements$rememberObservedSlot(
            int slot,
            CallbackInfoReturnable<GenericStack> cir) {
        var stack = cir.getReturnValue();
        if (Config.useIoBusOptimization()
                && stack != null
                && stack.what() instanceof AEItemKey itemKey) {
            appliedenhancements$lastObservedSlot = slot;
            appliedenhancements$lastObservedKey = itemKey;
        } else {
            appliedenhancements$clearObservedSlot();
        }
    }

    @Inject(method = "getAvailableStacks", at = @At("HEAD"))
    private void appliedenhancements$beginSlotIndexRebuild(KeyCounter output, CallbackInfo ci) {
        if (Config.useStorageBusSlotIndex()) {
            appliedenhancements$getSlotIndex().beginRebuild();
        } else if (appliedenhancements$slotIndex != null) {
            appliedenhancements$slotIndex.abortRebuild();
        }
    }

    @WrapOperation(method = "getAvailableStacks", at = @At(value = "INVOKE",
            target = "Lnet/minecraftforge/items/IItemHandler;getStackInSlot(I)Lnet/minecraft/world/item/ItemStack;"))
    private ItemStack appliedenhancements$recordListedSlot(
            IItemHandler inventory,
            int slot,
            Operation<ItemStack> original) {
        var stack = original.call(inventory, slot);
        if (appliedenhancements$slotIndex != null && !stack.isEmpty()) {
            appliedenhancements$slotIndex.record(AEItemKey.of(stack), slot);
        }
        return stack;
    }

    @Inject(method = "getAvailableStacks", at = @At("RETURN"))
    private void appliedenhancements$publishSlotIndex(KeyCounter output, CallbackInfo ci) {
        if (appliedenhancements$slotIndex != null) {
            appliedenhancements$slotIndex.commitRebuild();
        }
    }

    @WrapMethod(method = "extractExternal")
    private int appliedenhancements$extractFromIndexedSlots(
            AEKey what,
            int amount,
            Actionable mode,
            Operation<Integer> original) {
        if (amount <= 0
                || !(what instanceof AEItemKey itemKey)
                || !appliedenhancements$hasFastPath(itemKey)) {
            return original.call(what, amount, mode);
        }

        int observedSlot = -1;
        int indexedExtracted = 0;
        var candidates = Config.useStorageBusSlotIndex()
                && appliedenhancements$slotIndex != null
                ? appliedenhancements$slotIndex.candidates(itemKey) : null;
        if (Config.useIoBusOptimization()
                && itemKey.equals(appliedenhancements$lastObservedKey)) {
            observedSlot = appliedenhancements$lastObservedSlot;
            appliedenhancements$clearObservedSlot();
            if (observedSlot >= 0 && observedSlot < handler.getSlots()) {
                indexedExtracted = extractFromHandler(
                        handler, observedSlot, itemKey, amount, mode);
            }
        }

        if (indexedExtracted < amount
                && candidates != null) {
            indexedExtracted += appliedenhancements$extractCandidates(
                    candidates,
                    itemKey,
                    amount - indexedExtracted,
                    mode,
                    observedSlot);
        }

        if (indexedExtracted >= amount) {
            return amount;
        }

        // Simulations do not modify candidate slots, so a partial hint cannot be
        // added to a full scan without double-counting. The full result also covers
        // changes made by another mod since the last inventory listing.
        if (mode == Actionable.SIMULATE) {
            return original.call(what, amount, mode);
        }

        return indexedExtracted + original.call(what, amount - indexedExtracted, mode);
    }

    @Unique
    private StorageBusSlotIndex<AEItemKey> appliedenhancements$getSlotIndex() {
        if (appliedenhancements$slotIndex == null) {
            appliedenhancements$slotIndex = new StorageBusSlotIndex<>();
        }
        return appliedenhancements$slotIndex;
    }

    @Unique
    private boolean appliedenhancements$hasFastPath(AEItemKey itemKey) {
        boolean observedSlotAvailable = Config.useIoBusOptimization()
                && appliedenhancements$lastObservedSlot >= 0
                && itemKey.equals(appliedenhancements$lastObservedKey);
        boolean indexedSlotsAvailable = Config.useStorageBusSlotIndex()
                && appliedenhancements$slotIndex != null
                && !appliedenhancements$slotIndex.candidates(itemKey).isEmpty();
        return observedSlotAvailable || indexedSlotsAvailable;
    }

    @Unique
    private void appliedenhancements$clearObservedSlot() {
        appliedenhancements$lastObservedSlot = -1;
        appliedenhancements$lastObservedKey = null;
    }

    @Unique
    private int appliedenhancements$extractCandidates(
            StorageBusSlotIndex.CandidateSlots candidates,
            AEItemKey itemKey,
            int amount,
            Actionable mode,
            int slotToSkip) {
        int extracted = 0;
        int slotCount = handler.getSlots();

        for (int i = 0; i < candidates.size() && extracted < amount; i++) {
            int slot = candidates.get(i);
            if (slot < 0 || slot >= slotCount || slot == slotToSkip) {
                continue;
            }

            extracted += extractFromHandler(
                    handler, slot, itemKey, amount - extracted, mode);
        }

        return extracted;
    }
}
