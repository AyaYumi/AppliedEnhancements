package com.appliedenhancements.client;

import com.appliedenhancements.devices.EnhancedBusMenu;
import com.appliedenhancements.devices.client.EnhancedInterfaceScreen;
import com.appliedenhancements.devices.client.EnhancedBusScreen;
import appeng.init.client.InitScreens;
import com.appliedenhancements.AppliedEnhancements;
import com.appliedenhancements.client.menu.ItemContextMenuKeyMapping;
import com.appliedenhancements.client.menu.NetworkItemContextMenuClientEvents;
import com.appliedenhancements.client.plan.AelisPlanScreenEvents;
import com.appliedenhancements.client.tnt.GiantTntRenderer;
import com.appliedenhancements.client.tnt.GiantTntScreen;
import com.appliedenhancements.devices.interfaceblock.EnhancedInterfaceMenu;
import com.appliedenhancements.devices.interfaceblock.EnhancedInterfaceStockMenu;
import com.appliedenhancements.devices.interfaceblock.client.EnhancedInterfaceStockScreen;
import com.appliedenhancements.network.ClientConfigSyncEvents;
import com.appliedenhancements.tnt.GiantTnt;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Registers client hooks even when AELIS will only be enabled after login. */
@Mod(value = AppliedEnhancements.MODID, dist = Dist.CLIENT)
public final class AppliedEnhancementsClient {
    public AppliedEnhancementsClient(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
        modEventBus.addListener((RegisterMenuScreensEvent event) -> event.register(GiantTnt.MENU.get(), GiantTntScreen::new));
        modEventBus.addListener((EntityRenderersEvent.RegisterRenderers event) ->
                event.registerBlockEntityRenderer(GiantTnt.BLOCK_ENTITY.get(), GiantTntRenderer::new));
        modEventBus.addListener(AppliedEnhancementsClient::registerEnhancedInterfaceScreens);
        modEventBus.addListener(ItemContextMenuKeyMapping::register);
        NeoForge.EVENT_BUS.register(AelisPlanScreenEvents.class);
        NeoForge.EVENT_BUS.addListener(GiantTntRenderer::highlight);
        NeoForge.EVENT_BUS.register(NetworkItemContextMenuClientEvents.class);
        NeoForge.EVENT_BUS.register(ClientConfigSyncEvents.class);
    }

    private static void registerEnhancedInterfaceScreens(RegisterMenuScreensEvent event) {
        InitScreens.register(event, EnhancedBusMenu.IMPORT_TYPE, EnhancedBusScreen::new, "/screens/import_bus.json");
        InitScreens.register(event, EnhancedBusMenu.EXPORT_TYPE, EnhancedBusScreen::new, "/screens/export_bus.json");
        InitScreens.register(event, EnhancedInterfaceMenu.TYPE, EnhancedInterfaceScreen::new,
                "/screens/appliedenhancements/enhanced_interface.json");
        InitScreens.register(event, EnhancedInterfaceStockMenu.TYPE, EnhancedInterfaceStockScreen::new,
                "/screens/appliedenhancements/interface_stock.json");
    }
}
