package com.appliedenhancements.devices;

import appeng.api.AECapabilities;
import appeng.api.ids.AECreativeTabIds;
import appeng.api.parts.PartModels;
import appeng.api.upgrades.Upgrades;
import appeng.block.AEBaseBlockItem;
import appeng.blockentity.AEBaseBlockEntity;
import appeng.core.definitions.AEItems;
import appeng.items.parts.PartItem;
import com.appliedenhancements.AppliedEnhancements;
import com.appliedenhancements.devices.bus.EnhancedExportBusPart;
import com.appliedenhancements.devices.bus.EnhancedImportBusPart;
import com.appliedenhancements.devices.interfaceblock.EnhancedInterfaceBlock;
import com.appliedenhancements.devices.interfaceblock.EnhancedInterfaceBlockEntity;
import com.appliedenhancements.devices.interfaceblock.EnhancedInterfaceMenu;
import com.appliedenhancements.devices.interfaceblock.EnhancedInterfaceStockMenu;
import com.appliedenhancements.tnt.GiantTnt;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class EnhancedDevices {
    private static final String INTERFACE_ID = "enhanced_interface";
    private static final String IMPORT_ID = "enhanced_import_bus";
    private static final String EXPORT_ID = "enhanced_export_bus";
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(AppliedEnhancements.MODID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(AppliedEnhancements.MODID);
    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, AppliedEnhancements.MODID);
    private static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(Registries.MENU, AppliedEnhancements.MODID);

    public static final DeferredBlock<EnhancedInterfaceBlock> INTERFACE =
            BLOCKS.register(INTERFACE_ID, EnhancedInterfaceBlock::new);
    private static final DeferredHolder<Item, AEBaseBlockItem> INTERFACE_ITEM =
            ITEMS.register(INTERFACE_ID, () -> new AEBaseBlockItem(INTERFACE.get(), new Item.Properties()));
    private static final DeferredHolder<Item, PartItem<EnhancedImportBusPart>> IMPORT_BUS =
            ITEMS.register(IMPORT_ID, () -> new PartItem<>(new Item.Properties(),
                    EnhancedImportBusPart.class, EnhancedImportBusPart::new));
    private static final DeferredHolder<Item, PartItem<EnhancedExportBusPart>> EXPORT_BUS =
            ITEMS.register(EXPORT_ID, () -> new PartItem<>(new Item.Properties(),
                    EnhancedExportBusPart.class, EnhancedExportBusPart::new));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<EnhancedInterfaceBlockEntity>> INTERFACE_ENTITY =
            BLOCK_ENTITIES.register(INTERFACE_ID, EnhancedDevices::registerInterfaceEntity);

    static {
        MENUS.register(IMPORT_ID, () -> EnhancedBusMenu.IMPORT_TYPE);
        MENUS.register(EXPORT_ID, () -> EnhancedBusMenu.EXPORT_TYPE);
        MENUS.register(INTERFACE_ID, () -> EnhancedInterfaceMenu.TYPE);
        MENUS.register(INTERFACE_ID + "_stock_amount", () -> EnhancedInterfaceStockMenu.TYPE);
    }

    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
        ITEMS.register(bus);
        BLOCK_ENTITIES.register(bus);
        MENUS.register(bus);
        PartModels.registerModels(EnhancedImportBusPart.MODEL_BASE, EnhancedExportBusPart.MODEL_BASE);
        bus.addListener(EnhancedDevices::registerCapabilities);
        bus.addListener(EnhancedDevices::populateCreativeTab);
        bus.addListener((FMLCommonSetupEvent event) -> event.enqueueWork(EnhancedDevices::setup));
    }

    private static BlockEntityType<EnhancedInterfaceBlockEntity> registerInterfaceEntity() {
        var block = INTERFACE.get();
        var type = BlockEntityType.Builder.of(EnhancedDevices::createInterface, block).build(null);
        block.setBlockEntity(EnhancedInterfaceBlockEntity.class, type, null, null);
        AEBaseBlockEntity.registerBlockEntityItem(type, INTERFACE_ITEM.get());
        return type;
    }

    private static EnhancedInterfaceBlockEntity createInterface(BlockPos pos, BlockState state) {
        return new EnhancedInterfaceBlockEntity(INTERFACE_ENTITY.get(), pos, state);
    }

    private static void registerCapabilities(RegisterCapabilitiesEvent event) {
        var type = INTERFACE_ENTITY.get();
        event.registerBlockEntity(AECapabilities.IN_WORLD_GRID_NODE_HOST, type, (be, context) -> be);
        event.registerBlockEntity(Capabilities.ItemHandler.BLOCK, type, (be, side) -> be.getItemHandler());
        event.registerBlockEntity(AECapabilities.GENERIC_INTERNAL_INV, type, (be, side) -> be.getInterfaceLogic().getStorage());
        event.registerBlockEntity(AECapabilities.ME_STORAGE, type, (be, side) -> be.getInterfaceLogic().getInventory());
    }

    private static void populateCreativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == AECreativeTabIds.MAIN) {
            event.accept(INTERFACE_ITEM.get());
            event.accept(IMPORT_BUS.get());
            event.accept(EXPORT_BUS.get());
            event.accept(GiantTnt.ITEM.get());
        }
    }

    private static void setup() {
        Upgrades.add(AEItems.FUZZY_CARD, INTERFACE.get(), 1);
        Upgrades.add(AEItems.CRAFTING_CARD, INTERFACE.get(), 1);
        registerBusUpgrades(IMPORT_BUS.get());
        registerBusUpgrades(EXPORT_BUS.get());
        Upgrades.add(AEItems.INVERTER_CARD, IMPORT_BUS.get(), 1);
        Upgrades.add(AEItems.CRAFTING_CARD, EXPORT_BUS.get(), 1);
    }

    private static void registerBusUpgrades(Item bus) {
        Upgrades.add(AEItems.FUZZY_CARD, bus, 1);
        Upgrades.add(AEItems.REDSTONE_CARD, bus, 1);
        Upgrades.add(AEItems.CAPACITY_CARD, bus, 5);
        Upgrades.add(AEItems.SPEED_CARD, bus, 4);
    }

    private EnhancedDevices() {
    }
}
