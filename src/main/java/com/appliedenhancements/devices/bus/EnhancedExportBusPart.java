package com.appliedenhancements.devices.bus;

import org.jetbrains.annotations.Nullable;
import appeng.api.networking.ticking.IGridTickable;
import com.appliedenhancements.devices.TransferHost;
import com.appliedenhancements.devices.TransferSettings;
import com.appliedenhancements.devices.EnhancedBusMenu;
import net.minecraft.world.inventory.MenuType;

import appeng.api.AECapabilities;
import appeng.api.behaviors.GenericInternalInventory;
import appeng.api.config.Actionable;
import appeng.api.config.PowerMultiplier;
import appeng.api.config.Settings;
import appeng.api.config.YesNo;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.energy.IEnergySource;
import appeng.api.parts.IPartItem;
import appeng.api.parts.IPartModel;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.storage.MEStorage;
import appeng.core.AppEng;
import appeng.core.definitions.AEItems;
import appeng.parts.PartModel;
import appeng.parts.automation.ExportBusPart;
import com.appliedenhancements.AppliedEnhancements;
import com.appliedenhancements.Config;
import com.google.common.collect.ImmutableList;
import appeng.util.SettingsFrom;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Player;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.capabilities.BlockCapabilityCache;

public final class EnhancedExportBusPart extends ExportBusPart implements TransferHost {
    public static final ResourceLocation MODEL_BASE = AppliedEnhancements.id("part/enhanced_export_bus_base");
    private static final IPartModel ENHANCED_OFF = new PartModel(MODEL_BASE, AppEng.makeId("part/export_bus_off"));
    private static final IPartModel ENHANCED_ON = new PartModel(MODEL_BASE, AppEng.makeId("part/export_bus_on"));
    private static final IPartModel ENHANCED_HAS_CHANNEL = new PartModel(MODEL_BASE,
            AppEng.makeId("part/export_bus_has_channel"));

    private final BusTransferBuffer pending = new BusTransferBuffer(this);
    private @Nullable BlockCapabilityCache<GenericInternalInventory, Direction> genericCache;

    private final BusProbe probe = new BusProbe(this, false);

    @Override
    public TransferSettings.Kind transferKind() { return TransferSettings.Kind.EXPORT; }
    @Override
    public TransferSettings transferSettings() { return probe.settings; }
    @Override
    public void setTransferSettings(TransferSettings settings) { probe.changed(settings); }
    @Override
    public int activeTransfers() { return probe.working ? 2 : 0; }

    @Override
    protected MenuType<?> getMenuType() { return EnhancedBusMenu.EXPORT_TYPE; }

    public EnhancedExportBusPart(IPartItem<?> partItem) {
        super(partItem);
        getMainNode().addService(IGridTickable.class, probe);
    }

    private long transferLimit() {
        return Math.min(probe.settings.transferLimit(), Config.ENHANCED_EXPORT_BUS_TRANSFER_LIMIT.get());
    }

    @Override
    protected boolean doBusWork(IGrid grid) {
        var adjacent = getAdjacentInventory();
        var storage = grid.getStorageService();
        var network = storage.getInventory();
        var energy = grid.getEnergyService();
        var settings = getConfigManager();
        var scheduling = settings.getSetting(Settings.SCHEDULING_MODE);
        var fuzzyMode = settings.getSetting(Settings.FUZZY_MODE);
        boolean fuzzy = isUpgradedWith(AEItems.FUZZY_CARD);
        boolean crafting = isUpgradedWith(AEItems.CRAFTING_CARD);
        boolean craftOnly = crafting && settings.getSetting(Settings.CRAFT_ONLY) == YesNo.YES;
        long limit = transferLimit();
        if (pending.hasStack()) return pending.flushToNetwork(network, source, limit);
        long remaining = limit;
        int transfers = getOperationsPerTick();

        boolean delivered = false;
        int offset = 0;
        for (int slots = availableSlots(); offset < slots && remaining > 0 && transfers > 0; offset++) {
            int slot = getStartingSlot(scheduling, offset);
            var what = getConfig().getKey(slot);
            if (what == null) {
                continue;
            }

            long before = remaining;
            if (!craftOnly) {
                if (fuzzy) {
                    for (var candidate : ImmutableList.copyOf(storage.getCachedInventory().findFuzzy(what, fuzzyMode))) {
                        long moved = export(adjacent, network, energy, candidate.getKey(), remaining);
                        delivered |= moved > 0;
                        if (pending.hasStack()) return delivered;
                        if (moved > 0) {
                            remaining -= moved;
                            if (--transfers == 0 || remaining == 0) {
                                break;
                            }
                        }
                    }
                } else {
                    long moved = export(adjacent, network, energy, what, remaining);
                    delivered |= moved > 0;
                    if (pending.hasStack()) return delivered;
                    if (moved > 0) {
                        remaining -= moved;
                        transfers--;
                    }
                }
            }

            if (crafting && before == remaining) {
                // Keep automatic crafting requests at native operation sizes, not the bulk transfer ceiling.
                int factor = Math.max(1, what.getAmountPerOperation());
                long accepted = push(genericForKey(adjacent, what), what, Math.min(remaining, (long) transfers * factor),
                        Actionable.SIMULATE);
                if (accepted > 0) {
                    requestCrafting(grid.getCraftingService(), slot, what, accepted);
                    remaining -= accepted;
                    transfers -= (int) (1 + (accepted - 1) / factor);
                }
            }
        }

        if (remaining < limit) {
            updateSchedulingMode(scheduling, offset);
        }
        return delivered;
    }

    @Override
    public long insertCraftedItems(ICraftingLink link, AEKey what, long amount, Actionable mode) {
        if (amount <= 0 || !canDoBusWork()) {
            return 0;
        }
        long now = getLevel().getGameTime();
        if (!probe.canDeliverCrafted(now)) return 0;
        long moved = push(genericForKey(getAdjacentInventory(), what), what,
                Math.min(amount, transferLimit()), mode);
        if (moved > 0 && mode == Actionable.MODULATE) {
            probe.delivered(now);
            getMainNode().ifPresent((grid, node) -> grid.getTickManager().alertDevice(node));
        }
        return moved;
    }

    private long export(@Nullable GenericInternalInventory adjacent, MEStorage network, IEnergySource energy,
            AEKey what, long limit) {
        var generic = genericForKey(adjacent, what);
        long request = generic != null ? limit : Math.min(limit, Integer.MAX_VALUE);
        long available = BusTransfer.bounded(network.extract(what, request, Actionable.SIMULATE, source), request);
        double energyFactor = Math.max(1.0, what.getAmountPerOperation());
        long powered = poweredAmount(energy, available, energyFactor, Actionable.SIMULATE);
        long accepted = push(generic, what, powered, Actionable.SIMULATE);
        long paid = poweredAmount(energy, accepted, energyFactor, Actionable.MODULATE);
        if (paid == 0) {
            return 0;
        }

        var extracted = pending.extract(what, paid, () -> network.extract(what, paid, Actionable.MODULATE, source),
                amount -> amount > 0 ? new GenericStack(what, amount) : null);
        if (extracted == null) return 0;
        long deliveryLimit = Math.min(paid, pending.available());
        long inserted = generic != null
                ? BusTransfer.deliver(generic, pending, what, deliveryLimit, -1)
                : pending.deliver(deliveryLimit, count -> push(null, what, count, Actionable.MODULATE));
        pending.flushToNetwork(network, source, Long.MAX_VALUE);
        return inserted;
    }

    private @Nullable GenericInternalInventory getAdjacentInventory() {
        if (genericCache == null) {
            genericCache = BusTransfer.adjacentCapability(this, AECapabilities.GENERIC_INTERNAL_INV);
        }
        return genericCache.getCapability();
    }

    private static @Nullable GenericInternalInventory genericForKey(@Nullable GenericInternalInventory adjacent,
            AEKey what) {
        return adjacent != null && adjacent.isSupportedType(what) ? adjacent : null;
    }

    private long push(@Nullable GenericInternalInventory generic, AEKey what, long amount, Actionable mode) {
        if (amount <= 0) {
            return 0;
        }
        if (generic != null) {
            return BusTransfer.insert(generic, what, amount, mode);
        }

        // AE2's item strategy creates an int-sized stack but subtracts the remainder from the original amount.
        long request = Math.min(amount, Integer.MAX_VALUE);
        return BusTransfer.bounded(getExportStrategy().push(what, request, mode), request);
    }

    private static long poweredAmount(IEnergySource energy, long amount, double energyFactor, Actionable mode) {
        if (amount <= 0) {
            return 0;
        }
        double required = amount / energyFactor;
        double supplied = energy.extractAEPower(required, mode, PowerMultiplier.CONFIG);
        // Keep the exact long amount when fully powered; do not round-trip through double unnecessarily.
        return supplied >= required ? amount : BusTransfer.bounded((long) (supplied * energyFactor + 0.9), amount);
    }

    @Override
    public void readFromNBT(CompoundTag tag, HolderLookup.Provider registries) {
        super.readFromNBT(tag, registries);
        pending.read(tag, registries);
        probe.settings = TransferSettings.read(tag);
    }

    @Override
    public void writeToNBT(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeToNBT(tag, registries);
        pending.write(tag, registries);
        probe.settings.write(tag);
    }

    @Override
    public void exportSettings(SettingsFrom mode, DataComponentMap.Builder builder) {
        super.exportSettings(mode, builder);
        pending.exportSettings(mode, builder);
        if (mode == SettingsFrom.DISMANTLE_ITEM) probe.settings.pack(builder);
    }

    @Override
    public void importSettings(SettingsFrom mode, DataComponentMap input, @Nullable Player player) {
        super.importSettings(mode, input, player);
        pending.importSettings(mode, input);
        if (mode == SettingsFrom.DISMANTLE_ITEM) probe.settings = TransferSettings.unpack(input);
    }

    @Override
    public IPartModel getStaticModels() {
        return !isPowered() ? ENHANCED_OFF : isActive() ? ENHANCED_HAS_CHANNEL : ENHANCED_ON;
    }
}
