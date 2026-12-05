package com.appliedenhancements.devices.interfaceblock;

import java.util.List;

import org.jetbrains.annotations.Nullable;

import appeng.api.behaviors.GenericInternalInventory;
import appeng.api.storage.MEStorage;
import appeng.capabilities.Capabilities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.items.IItemHandler;

import com.appliedenhancements.devices.TransferHost;
import com.appliedenhancements.devices.TransferSettings;
import appeng.api.config.Actionable;
import appeng.api.inventories.InternalInventory;
import appeng.api.networking.GridHelper;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IGridNodeListener;
import appeng.api.networking.IManagedGridNode;
import appeng.api.stacks.AEItemKey;
import appeng.blockentity.grid.AENetworkBlockEntity;
import appeng.helpers.InterfaceLogicHost;
import appeng.helpers.externalstorage.GenericStackItemStorage;
import appeng.me.helpers.BlockEntityNodeListener;
import appeng.menu.ISubMenu;
import appeng.menu.MenuOpener;
import appeng.menu.locator.MenuLocator;
import appeng.util.SettingsFrom;

public final class EnhancedInterfaceBlockEntity extends AENetworkBlockEntity implements InterfaceLogicHost, TransferHost {
    private static final String PACKED_STOCK = "appliedenhancements:interface_stock";
    private static final IGridNodeListener<EnhancedInterfaceBlockEntity> NODE_LISTENER = new BlockEntityNodeListener<>() {
        @Override
        public void onGridChanged(EnhancedInterfaceBlockEntity owner, IGridNode node) {
            owner.logic.gridChanged();
        }
    };

    private final EnhancedInterfaceLogic logic = new EnhancedInterfaceLogic(getMainNode(), this, getItemFromBlockEntity());
    private final IItemHandler itemHandler = new GenericStackItemStorage(logic.getStorage()) {
        @Override
        public ItemStack extractItem(int slot, int amount, boolean simulate) {
            var storage = logic.getStorage();
            if (amount > 0 && storage.getKey(slot) instanceof AEItemKey item) {
                int extracted = (int) storage.extract(slot, item, Math.min(amount, item.getMaxStackSize()),
                        Actionable.ofSimulate(simulate));
                return item.toStack(extracted);
            }
            return ItemStack.EMPTY;
        }
    };

    private LazyOptional<IItemHandler> itemCapability = LazyOptional.of(() -> itemHandler);
    private LazyOptional<GenericInternalInventory> inventoryCapability = LazyOptional.of(logic::getStorage);
    private LazyOptional<MEStorage> storageCapability = LazyOptional.empty();

    public EnhancedInterfaceBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    @Override
    protected IManagedGridNode createMainNode() {
        return GridHelper.createManagedNode(this, NODE_LISTENER);
    }

    @Override
    protected Item getItemFromBlockEntity() {
        return getBlockState().getBlock().asItem();
    }

    @Override
    public void onMainNodeStateChanged(IGridNodeListener.State reason) {
        if (getMainNode().hasGridBooted()) {
            logic.notifyNeighbors();
        }
    }

    @Override
    public EnhancedInterfaceLogic getInterfaceLogic() {
        return logic;
    }

    @Override
    public TransferSettings.Kind transferKind() { return TransferSettings.Kind.INTERFACE; }
    @Override
    public TransferSettings transferSettings() { return logic.automation.settings(); }
    @Override
    public int activeTransfers() { return logic.automation.active(); }
    @Override
    public void setTransferSettings(TransferSettings settings) {
        logic.automation.configure(settings);
        saveChanges();
        getMainNode().ifPresent((grid, node) -> grid.getTickManager().alertDevice(node));
    }

    @Override
    public <T> LazyOptional<T> getCapability(Capability<T> capability, @Nullable Direction side) {
        if (capability == ForgeCapabilities.ITEM_HANDLER) return itemCapability.cast();
        if (capability == Capabilities.GENERIC_INTERNAL_INV) return inventoryCapability.cast();
        if (capability == Capabilities.STORAGE) {
            if (!isRemoved() && !storageCapability.isPresent()) {
                var storage = logic.getInventory();
                if (storage != null) storageCapability = LazyOptional.of(() -> storage);
            }
            return storageCapability.cast();
        }
        return super.getCapability(capability, side);
    }

    void invalidateStorageCapability() {
        storageCapability.invalidate();
        storageCapability = LazyOptional.empty();
    }

    @Override
    public void invalidateCaps() {
        super.invalidateCaps();
        itemCapability.invalidate();
        inventoryCapability.invalidate();
        invalidateStorageCapability();
    }

    @Override
    public void reviveCaps() {
        super.reviveCaps();
        itemCapability = LazyOptional.of(() -> itemHandler);
        inventoryCapability = LazyOptional.of(logic::getStorage);
    }

    @Override
    public ItemStack getMainMenuIcon() {
        return new ItemStack(getItemFromBlockEntity());
    }

    @Override
    public @Nullable InternalInventory getSubInventory(ResourceLocation id) {
        return UPGRADES.equals(id) ? logic.getUpgrades() : super.getSubInventory(id);
    }

    @Override
    public void openMenu(Player player, MenuLocator locator) {
        MenuOpener.open(EnhancedInterfaceMenu.TYPE, player, locator);
    }

    @Override
    public void returnToMainMenu(Player player, ISubMenu subMenu) {
        MenuOpener.returnTo(EnhancedInterfaceMenu.TYPE, player, subMenu.getLocator());
    }

    @Override
    public void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        logic.writeToNBT(tag);
    }

    @Override
    public void loadTag(CompoundTag tag) {
        super.loadTag(tag);
        logic.readFromNBT(tag);
    }

    @Override
    public void addAdditionalDrops(Level level, BlockPos pos, List<ItemStack> drops) {
        super.addAdditionalDrops(level, pos, drops);
        logic.addDrops(drops);
    }

    @Override
    public void clearContent() {
        super.clearContent();
        logic.clearContent();
    }

    @Override
    public void exportSettings(SettingsFrom mode, CompoundTag builder, @Nullable Player player) {
        super.exportSettings(mode, builder, player);
        if (mode == SettingsFrom.DISMANTLE_ITEM && getLevel() != null) {
            var packed = new CompoundTag();
            logic.writeInventories(packed);
            if (!packed.isEmpty()) {
                builder.put(PACKED_STOCK, packed);
            }
        }
    }

    @Override
    public void importSettings(SettingsFrom mode, CompoundTag input, @Nullable Player player) {
        super.importSettings(mode, input, player);
        if (mode == SettingsFrom.DISMANTLE_ITEM && input.contains(PACKED_STOCK) && getLevel() != null) {
            logic.readInventories(input.getCompound(PACKED_STOCK));
        }
    }
}
