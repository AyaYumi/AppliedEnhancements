package com.appliedenhancements.client;

import com.appliedenhancements.devices.EnhancedBusMenu;
import com.appliedenhancements.devices.client.EnhancedInterfaceScreen;
import com.appliedenhancements.devices.client.EnhancedBusScreen;
import appeng.init.client.InitScreens;
import com.appliedenhancements.AppliedEnhancements;
import com.appliedenhancements.client.tnt.GiantTntRenderer;
import com.appliedenhancements.client.tnt.GiantTntScreen;
import com.appliedenhancements.devices.interfaceblock.EnhancedInterfaceMenu;
import com.appliedenhancements.devices.interfaceblock.EnhancedInterfaceStockMenu;
import com.appliedenhancements.devices.interfaceblock.client.EnhancedInterfaceStockScreen;
import com.appliedenhancements.tnt.GiantTnt;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraftforge.common.MinecraftForge;

@Mod.EventBusSubscriber(modid = AppliedEnhancements.MODID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class AppliedEnhancementsClient {
    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(GiantTnt.BLOCK_ENTITY.get(), GiantTntRenderer::new);
    }

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        MinecraftForge.EVENT_BUS.addListener(GiantTntRenderer::highlight);
        event.enqueueWork(() -> {
            MenuScreens.register(GiantTnt.MENU.get(), GiantTntScreen::new);
            InitScreens.register(EnhancedBusMenu.IMPORT_TYPE, EnhancedBusScreen::new, "/screens/import_bus.json");
            InitScreens.register(EnhancedBusMenu.EXPORT_TYPE, EnhancedBusScreen::new, "/screens/export_bus.json");
            InitScreens.register(EnhancedInterfaceMenu.TYPE, EnhancedInterfaceScreen::new,
                    "/screens/appliedenhancements/enhanced_interface.json");
            InitScreens.register(EnhancedInterfaceStockMenu.TYPE, EnhancedInterfaceStockScreen::new,
                    "/screens/appliedenhancements/interface_stock.json");
        });
    }
}
