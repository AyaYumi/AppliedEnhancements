package com.appliedenhancements.devices.interfaceblock;

import java.util.List;

import org.jetbrains.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.items.IItemHandler;

import com.appliedenhancements.devices.TransferHost;
import com.appliedenhancements.devices.TransferSettings;
import appeng.api.config.Actionable;
import appeng.api.inventories.InternalInventory;
import appeng.api.networking.GridHelper;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IGridNodeListener;
import appeng.api.networking.IManagedGridNode;
import appeng.api.stacks.AEItemKey;
import appeng.blockentity.grid.AENetworkedBlockEntity;
import appeng.helpers.InterfaceLogicHost;
import appeng.helpers.externalstorage.GenericStackItemStorage;
import appeng.me.helpers.BlockEntityNodeListener;
import appeng.menu.ISubMenu;
import appeng.menu.MenuOpener;
import appeng.menu.locator.MenuHostLocator;
import appeng.util.SettingsFrom;

public final class EnhancedInterfaceBlockEntity extends AENetworkedBlockEntity implements InterfaceLogicHost, TransferHost {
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

    public IItemHandler getItemHandler() {
        return itemHandler;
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
    public void openMenu(Player player, MenuHostLocator locator) {
        MenuOpener.open(EnhancedInterfaceMenu.TYPE, player, locator);
    }

    @Override
    public void returnToMainMenu(Player player, ISubMenu subMenu) {
        MenuOpener.returnTo(EnhancedInterfaceMenu.TYPE, player, subMenu.getLocator());
    }

    @Override
    public void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        logic.writeToNBT(tag, registries);
    }

    @Override
    public void loadTag(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadTag(tag, registries);
        logic.readFromNBT(tag, registries);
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
    public void exportSettings(SettingsFrom mode, DataComponentMap.Builder builder, @Nullable Player player) {
        super.exportSettings(mode, builder, player);
        if (mode == SettingsFrom.DISMANTLE_ITEM && getLevel() != null) {
            var packed = new CompoundTag();
            logic.writeInventories(packed, getLevel().registryAccess());
            if (!packed.isEmpty()) {
                var data = builder.build().getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
                data.put(PACKED_STOCK, packed);
                builder.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
            }
        }
    }

    @Override
    public void importSettings(SettingsFrom mode, DataComponentMap input, @Nullable Player player) {
        super.importSettings(mode, input, player);
        if (mode == SettingsFrom.DISMANTLE_ITEM && getLevel() != null) {
            var data = input.get(DataComponents.CUSTOM_DATA);
            if (data != null) {
                var tag = data.copyTag();
                if (tag.contains(PACKED_STOCK)) logic.readInventories(tag.getCompound(PACKED_STOCK), getLevel().registryAccess());
            }
        }
    }
}
