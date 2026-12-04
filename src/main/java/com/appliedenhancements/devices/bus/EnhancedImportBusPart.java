package com.appliedenhancements.devices.bus;

import java.util.function.Predicate;

import org.jetbrains.annotations.Nullable;
import appeng.api.networking.ticking.IGridTickable;
import com.appliedenhancements.devices.TransferHost;
import com.appliedenhancements.devices.TransferSettings;
import com.appliedenhancements.devices.EnhancedBusMenu;
import net.minecraft.world.inventory.MenuType;

import appeng.api.config.IncludeExclude;
import appeng.api.networking.IGrid;
import appeng.api.parts.IPartItem;
import appeng.api.parts.IPartModel;
import appeng.api.stacks.AEKeyType;
import appeng.core.AppEng;
import appeng.core.definitions.AEItems;
import appeng.parts.PartModel;
import appeng.parts.automation.ImportBusPart;
import com.appliedenhancements.AppliedEnhancements;
import com.appliedenhancements.Config;
import appeng.util.SettingsFrom;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Player;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

public final class EnhancedImportBusPart extends ImportBusPart implements TransferHost {
    public static final ResourceLocation MODEL_BASE = AppliedEnhancements.id("part/enhanced_import_bus_base");
    private static final IPartModel ENHANCED_OFF = new PartModel(MODEL_BASE, AppEng.makeId("part/import_bus_off"));
    private static final IPartModel ENHANCED_ON = new PartModel(MODEL_BASE, AppEng.makeId("part/import_bus_on"));
    private static final IPartModel ENHANCED_HAS_CHANNEL = new PartModel(MODEL_BASE,
            AppEng.makeId("part/import_bus_has_channel"));

    private final Predicate<AEKeyType> enabledKeyTypes = getKeyTypeSelection().enabledPredicate();
    private final BusTransferBuffer pending = new BusTransferBuffer(this);
    private @Nullable AdjacentTransfers adjacent;

    private final BusProbe probe = new BusProbe(this, true);

    @Override
    public TransferSettings.Kind transferKind() { return TransferSettings.Kind.IMPORT; }
    @Override
    public TransferSettings transferSettings() { return probe.settings; }
    @Override
    public void setTransferSettings(TransferSettings settings) { probe.changed(settings); }
    @Override
    public int activeTransfers() { return probe.working ? 1 : 0; }

    @Override
    protected MenuType<?> getMenuType() { return EnhancedBusMenu.IMPORT_TYPE; }

    public EnhancedImportBusPart(IPartItem<?> partItem) {
        super(partItem);
        getMainNode().addService(IGridTickable.class, probe);
    }

    @Override
    protected boolean doBusWork(IGrid grid) {
        var network = grid.getStorageService().getInventory();
        long limit = Math.min(probe.settings.transferLimit(), Config.ENHANCED_IMPORT_BUS_TRANSFER_LIMIT.get());
        if (pending.hasStack()) return pending.flushToNetwork(network, source, limit);
        if (adjacent == null) {
            adjacent = new AdjacentTransfers((ServerLevel) getLevel(),
                    getBlockEntity().getBlockPos(), getSide(), source, pending);
        }
        var filter = getFilter();
        var mode = isUpgradedWith(AEItems.INVERTER_CARD) ? IncludeExclude.BLACKLIST : IncludeExclude.WHITELIST;
        return adjacent.pull(network, limit, getOperationsPerTick(), enabledKeyTypes, key -> filter.matchesFilter(key, mode));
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
