package com.appliedenhancements.devices.bus;

import java.util.function.Predicate;

import org.jetbrains.annotations.Nullable;

import appeng.api.AECapabilities;
import appeng.api.behaviors.GenericInternalInventory;
import appeng.api.config.Actionable;
import appeng.api.config.IncludeExclude;
import appeng.api.networking.IGrid;
import appeng.api.parts.IPartItem;
import appeng.api.parts.IPartModel;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.GenericStack;
import appeng.api.storage.MEStorage;
import appeng.core.AppEng;
import appeng.core.definitions.AEItems;
import appeng.parts.PartModel;
import appeng.parts.automation.ImportBusPart;
import com.appliedenhancements.AppliedEnhancements;
import com.appliedenhancements.Config;
import appeng.util.SettingsFrom;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Player;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.capabilities.BlockCapabilityCache;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;

public final class EnhancedImportBusPart extends ImportBusPart {
    public static final ResourceLocation MODEL_BASE = AppliedEnhancements.id("part/enhanced_import_bus_base");
    private static final IPartModel ENHANCED_OFF = new PartModel(MODEL_BASE, AppEng.makeId("part/import_bus_off"));
    private static final IPartModel ENHANCED_ON = new PartModel(MODEL_BASE, AppEng.makeId("part/import_bus_on"));
    private static final IPartModel ENHANCED_HAS_CHANNEL = new PartModel(MODEL_BASE,
            AppEng.makeId("part/import_bus_has_channel"));

    private final Predicate<AEKeyType> enabledKeyTypes = getKeyTypeSelection().enabledPredicate();
    private final BusTransferBuffer pending = new BusTransferBuffer(this);
    private @Nullable BlockCapabilityCache<GenericInternalInventory, Direction> genericCache;
    private @Nullable BlockCapabilityCache<IItemHandler, Direction> itemCache;
    private @Nullable BlockCapabilityCache<IFluidHandler, Direction> fluidCache;

    public EnhancedImportBusPart(IPartItem<?> partItem) {
        super(partItem);
    }

    @Override
    protected boolean doBusWork(IGrid grid) {
        if (genericCache == null) {
            genericCache = BusTransfer.adjacentCapability(this, AECapabilities.GENERIC_INTERNAL_INV);
        }
        var generic = genericCache.getCapability();
        var network = grid.getStorageService().getInventory();
        var filter = getFilter();
        var mode = isUpgradedWith(AEItems.INVERTER_CARD) ? IncludeExclude.BLACKLIST : IncludeExclude.WHITELIST;
        long limit = Config.ENHANCED_IMPORT_BUS_TRANSFER_LIMIT.get();
        if (pending.hasStack()) return pending.flushToNetwork(network, source, limit);
        long remaining = limit;
        // Acceleration increases the number of transfers, not the raw amount ceiling shared by all key types.
        int transfers = getOperationsPerTick();

        if (generic != null && generic.canExtract()) {
            for (int slot = 0, slots = generic.size(); slot < slots && remaining > 0 && transfers > 0; slot++) {
                var what = generic.getKey(slot);
                if (what != null && enabledKeyTypes.test(what.getType()) && filter.matchesFilter(what, mode)) {
                    long moved = importGeneric(generic, slot, what, remaining, network);
                    if (pending.hasStack()) return true;
                    if (moved > 0) {
                        remaining -= moved;
                        transfers--;
                    }
                }
            }
        }

        if (remaining > 0 && transfers > 0 && enabledKeyTypes.test(AEKeyType.items())
                && (generic == null || !generic.isSupportedType(AEKeyType.items()))) {
            if (itemCache == null) {
                itemCache = BusTransfer.adjacentCapability(this, Capabilities.ItemHandler.BLOCK);
            }
            var items = itemCache.getCapability();
            if (items != null) {
                for (int slot = 0, slots = items.getSlots(); slot < slots && remaining > 0 && transfers > 0; slot++) {
                    var what = AEItemKey.of(items.getStackInSlot(slot));
                    if (what != null && filter.matchesFilter(what, mode)) {
                        long moved = importItem(items, slot, what, (int) Math.min(remaining, Integer.MAX_VALUE), network);
                        if (pending.hasStack()) return true;
                        if (moved > 0) {
                            remaining -= moved;
                            transfers--;
                        }
                    }
                }
            }
        }

        if (remaining > 0 && transfers > 0 && enabledKeyTypes.test(AEKeyType.fluids())
                && (generic == null || !generic.isSupportedType(AEKeyType.fluids()))) {
            if (fluidCache == null) {
                fluidCache = BusTransfer.adjacentCapability(this, Capabilities.FluidHandler.BLOCK);
            }
            var fluids = fluidCache.getCapability();
            if (fluids != null) {
                for (int tank = 0, tanks = fluids.getTanks(); tank < tanks && remaining > 0 && transfers > 0; tank++) {
                    var what = AEFluidKey.of(fluids.getFluidInTank(tank));
                    if (what != null && filter.matchesFilter(what, mode)) {
                        long moved = importFluid(fluids, what, (int) Math.min(remaining, Integer.MAX_VALUE), network);
                        if (pending.hasStack()) return true;
                        if (moved > 0) {
                            remaining -= moved;
                            transfers--;
                        }
                    }
                }
            }
        }
        return remaining < limit;
    }

    private long importGeneric(GenericInternalInventory adjacent, int slot, AEKey what, long limit, MEStorage network) {
        long request = Math.min(limit, adjacent.getAmount(slot));
        if (request <= 0) {
            return 0;
        }
        long available = BusTransfer.bounded(adjacent.extract(slot, what, request, Actionable.SIMULATE), request);
        long accepted = BusTransfer.insert(network, what, available, Actionable.SIMULATE, source);
        if (accepted == 0) {
            return 0;
        }

        var extracted = pending.extract(what, accepted,
                () -> adjacent.extract(slot, what, accepted, Actionable.MODULATE),
                amount -> amount > 0 ? new GenericStack(what, amount) : null);
        if (extracted == null) return 0;
        long inserted = insertIntoNetwork(network, what, accepted);
        if (pending.available() > 0) BusTransfer.deliver(adjacent, pending, what, pending.available(), slot);
        return inserted;
    }

    private long importItem(IItemHandler adjacent, int slot, AEItemKey what, int limit, MEStorage network) {
        // Use one bounded extraction per slot, even when the handler only returns one stack per request.
        var simulated = adjacent.extractItem(slot, limit, true);
        if (!what.matches(simulated)) {
            return 0;
        }
        long accepted = BusTransfer.insert(network, what, Math.min(limit, simulated.getCount()), Actionable.SIMULATE,
                source);
        if (accepted == 0) {
            return 0;
        }

        var taken = pending.extract(what, accepted, () -> adjacent.extractItem(slot, (int) accepted, false),
                stack -> stack.isEmpty() ? null : new GenericStack(AEItemKey.of(stack), stack.getCount()));
        if (taken == null || taken.isEmpty()) return 0;
        var actual = AEItemKey.of(taken);
        long inserted = what.equals(actual) ? insertIntoNetwork(network, what, accepted) : 0;
        if (pending.available() > 0) {
            returnItems(adjacent, slot, actual);
            for (int other = 0, slots = adjacent.getSlots(); other < slots && pending.available() > 0; other++) {
                if (other != slot) returnItems(adjacent, other, actual);
            }
        }
        if (!what.equals(actual)) pending.quarantineUnexpectedKey();
        return inserted;
    }

    private long importFluid(IFluidHandler adjacent, AEFluidKey what, int limit, MEStorage network) {
        var simulated = adjacent.drain(what.toStack(limit), IFluidHandler.FluidAction.SIMULATE);
        if (simulated.isEmpty() || !what.matches(simulated)) {
            return 0;
        }
        long accepted = BusTransfer.insert(network, what, Math.min(limit, simulated.getAmount()), Actionable.SIMULATE,
                source);
        if (accepted == 0) {
            return 0;
        }

        var taken = pending.extract(what, accepted,
                () -> adjacent.drain(what.toStack((int) accepted), IFluidHandler.FluidAction.EXECUTE),
                stack -> stack.isEmpty() ? null : new GenericStack(AEFluidKey.of(stack), stack.getAmount()));
        if (taken == null || taken.isEmpty()) return 0;
        var actual = AEFluidKey.of(taken);
        long inserted = what.equals(actual) ? insertIntoNetwork(network, what, accepted) : 0;
        pending.deliver(Integer.MAX_VALUE,
                amount -> adjacent.fill(taken.copyWithAmount((int) amount), IFluidHandler.FluidAction.EXECUTE));
        if (!what.equals(actual)) pending.quarantineUnexpectedKey();
        return inserted;
    }

    private long insertIntoNetwork(MEStorage network, AEKey what, long limit) {
        return pending.deliver(limit, count -> network.insert(what, count, Actionable.MODULATE, source));
    }

    private void returnItems(IItemHandler adjacent, int slot, AEItemKey what) {
        pending.deliver(Integer.MAX_VALUE, count -> count
                - adjacent.insertItem(slot, what.toStack((int) count), false).getCount());
    }

    @Override
    public void readFromNBT(CompoundTag tag, HolderLookup.Provider registries) {
        super.readFromNBT(tag, registries);
        pending.read(tag, registries);
    }

    @Override
    public void writeToNBT(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeToNBT(tag, registries);
        pending.write(tag, registries);
    }

    @Override
    public void exportSettings(SettingsFrom mode, DataComponentMap.Builder builder) {
        super.exportSettings(mode, builder);
        pending.exportSettings(mode, builder);
    }

    @Override
    public void importSettings(SettingsFrom mode, DataComponentMap input, @Nullable Player player) {
        super.importSettings(mode, input, player);
        pending.importSettings(mode, input);
    }

    @Override
    public IPartModel getStaticModels() {
        return !isPowered() ? ENHANCED_OFF : isActive() ? ENHANCED_HAS_CHANNEL : ENHANCED_ON;
    }
}
