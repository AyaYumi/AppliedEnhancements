package com.appliedenhancements;

import org.slf4j.Logger;

import com.appliedenhancements.config.ConfigFileMigration;
import com.appliedenhancements.config.PlannerIntegration;
import com.github.appliedenhancements.network.CraftingCalculationProgressPayload;
import com.github.appliedenhancements.network.CraftingCalculationPathPayload;
import com.appliedenhancements.network.NetworkHandler;
import com.appliedenhancements.network.ServerConfigSyncEvents;
import com.appliedenhancements.network.ServerConfigSyncPayload;
import com.appliedenhancements.runtime.AelisSmartCycleBatchProvider;
import com.mojang.logging.LogUtils;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Applied Enhancements - Universal AE2 system enhancements
 *
 * Provides performance improvements and compatibility fixes for Applied Energistics 2:
 * - Pattern input validation caching
 * - Container item lookup caching
 * - Long-range crafting order support
 * - AE2WTLib wireless terminal compatibility
 * - Batch provider API for third-party integration
 */
@Mod(AppliedEnhancements.MODID)
public class AppliedEnhancements {
    public static final String MODID = "appliedenhancements";
    public static final String MOD_ID = MODID;
    public static final Logger LOGGER = LogUtils.getLogger();

    public AppliedEnhancements(IEventBus modEventBus, ModContainer modContainer) {
        DeferredRegister.Items items = DeferredRegister.createItems(MODID);
        items.registerSimpleItem("giant_tnt");
        items.register(modEventBus);

        if (PlannerIntegration.enabled()) {
            modEventBus.addListener(this::commonSetup);
            modEventBus.addListener(this::registerPayloads);
            ServerConfigSyncEvents.register(modEventBus);
        }

        ConfigFileMigration.migrate(FMLPaths.CONFIGDIR.get());
        modContainer.registerConfig(ModConfig.Type.COMMON, Config.SPEC, ConfigFileMigration.COMMON_FILE);
    }

    private void commonSetup(final FMLCommonSetupEvent event) {
        event.enqueueWork(AelisSmartCycleBatchProvider::registerOmniAdapters);
    }

    public static net.minecraft.resources.ResourceLocation id(String path) {
        return net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(MODID, path);
    }

    private void registerPayloads(final RegisterPayloadHandlersEvent event) {
        final PayloadRegistrar registrar = event.registrar("12");
        NetworkHandler.register(registrar);
        ServerConfigSyncPayload.register(registrar);
        CraftingCalculationProgressPayload.register(registrar);
        CraftingCalculationPathPayload.register(registrar);
    }
}
