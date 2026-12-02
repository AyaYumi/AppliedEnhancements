package com.appliedenhancements.client;

import appeng.client.gui.implementations.InterfaceScreen;
import appeng.init.client.InitScreens;
import com.appliedenhancements.AppliedEnhancements;
import com.appliedenhancements.client.menu.ItemContextMenuKeyMapping;
import com.appliedenhancements.client.menu.NetworkItemContextMenuClientEvents;
import com.appliedenhancements.client.plan.AelisPlanScreenEvents;
import com.appliedenhancements.client.tnt.GiantTntScreen;
import com.appliedenhancements.config.PlannerIntegration;
import com.appliedenhancements.devices.interfaceblock.EnhancedInterfaceMenu;
import com.appliedenhancements.devices.interfaceblock.EnhancedInterfaceStockMenu;
import com.appliedenhancements.devices.interfaceblock.client.EnhancedInterfaceStockScreen;
import com.appliedenhancements.network.ClientConfigSyncEvents;
import com.appliedenhancements.tnt.GiantTnt;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Client-only entrypoint; do not initialize keys or attach screen listeners in native AE2 mode. */
@Mod(value = AppliedEnhancements.MODID, dist = Dist.CLIENT)
public final class AppliedEnhancementsClient {
    public AppliedEnhancementsClient(IEventBus modEventBus) {
        modEventBus.addListener((RegisterMenuScreensEvent event) -> event.register(GiantTnt.MENU.get(), GiantTntScreen::new));
        modEventBus.addListener(AppliedEnhancementsClient::registerEnhancedInterfaceScreens);
        if (!PlannerIntegration.enabled()) return;

        modEventBus.addListener(ItemContextMenuKeyMapping::register);
        NeoForge.EVENT_BUS.register(AelisPlanScreenEvents.class);
        NeoForge.EVENT_BUS.register(NetworkItemContextMenuClientEvents.class);
        NeoForge.EVENT_BUS.register(ClientConfigSyncEvents.class);
    }

    private static void registerEnhancedInterfaceScreens(RegisterMenuScreensEvent event) {
        InitScreens.register(event, EnhancedInterfaceMenu.TYPE, InterfaceScreen<EnhancedInterfaceMenu>::new,
                "/screens/interface.json");
        InitScreens.register(event, EnhancedInterfaceStockMenu.TYPE, EnhancedInterfaceStockScreen::new,
                "/screens/set_stock_amount.json");
    }
}
