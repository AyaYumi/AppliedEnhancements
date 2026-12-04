package com.appliedenhancements;

import com.appliedenhancements.network.GridPlanningMenuPayload;

import java.util.UUID;

import appeng.api.networking.security.IActionSource;
import appeng.me.helpers.IGridConnectedBlockEntity;
import org.slf4j.Logger;

import com.appliedenhancements.api.AelisPlannerControlApi;
import com.appliedenhancements.config.ConfigFileMigration;
import com.appliedenhancements.config.PlannerIntegration;
import com.appliedenhancements.devices.EnhancedDevices;
import com.appliedenhancements.tnt.GiantTnt;
import com.github.appliedenhancements.network.CraftingCalculationProgressPayload;
import com.github.appliedenhancements.network.CraftingCalculationPathPayload;
import com.appliedenhancements.network.NetworkHandler;
import com.appliedenhancements.network.ServerConfigSyncEvents;
import com.appliedenhancements.network.ServerConfigSyncPayload;
import com.appliedenhancements.runtime.AelisOrderStore;
import com.appliedenhancements.runtime.AelisSmartCycleBatchProvider;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.logging.LogUtils;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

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
        GiantTnt.register(modEventBus);
        EnhancedDevices.register(modEventBus);

        modEventBus.addListener(this::commonSetup);
        modEventBus.addListener(this::registerPayloads);
        modEventBus.addListener(this::onConfigLoaded);
        modEventBus.addListener(this::onConfigReloaded);
        ServerConfigSyncEvents.register();
        NeoForge.EVENT_BUS.addListener(AppliedEnhancements::registerCommands);

        ConfigFileMigration.migrate(FMLPaths.CONFIGDIR.get());
        modContainer.registerConfig(ModConfig.Type.COMMON, Config.SPEC, ConfigFileMigration.COMMON_FILE);
    }

    private void onConfigLoaded(net.neoforged.fml.event.config.ModConfigEvent.Loading event) {
        if (MODID.equals(event.getConfig().getModId())) {
            PlannerIntegration.applyConfig(Config.ENABLE_AUTOMATIC_AELIS_PLANNER.get(), false);
        }
    }

    private void onConfigReloaded(net.neoforged.fml.event.config.ModConfigEvent.Reloading event) {
        if (MODID.equals(event.getConfig().getModId())) {
            PlannerIntegration.applyConfig(Config.ENABLE_AUTOMATIC_AELIS_PLANNER.get(), true);
            ServerConfigSyncEvents.syncCurrentSettings();
        }
    }

    private static void registerCommands(RegisterCommandsEvent event) {
        var recover = Commands.literal("recover")
                .then(Commands.argument("ticket", UuidArgument.uuid())
                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                                AelisOrderStore.get(context.getSource().getLevel()).recoverableTickets(), builder))
                        .then(Commands.argument("target", BlockPosArgument.blockPos())
                                .executes(context -> refundOrder(context.getSource(),
                                        UuidArgument.getUuid(context, "ticket"),
                                        BlockPosArgument.getLoadedBlockPos(context, "target")))));
        event.getDispatcher().register(Commands.literal("aelis")
                .requires(source -> source.hasPermission(2))
                .executes(context -> reportPlannerState(context.getSource(), false))
                .then(Commands.argument("enabled", BoolArgumentType.bool()).executes(context -> {
                    AelisPlannerControlApi.setEnabled(BoolArgumentType.getBool(context, "enabled"));
                    reportPlannerState(context.getSource(), true);
                    return 1;
                }))
                .then(recover));
    }

    private static int refundOrder(CommandSourceStack source, UUID ticket, BlockPos target) {
        var level = source.getLevel();
        var block = level.getBlockEntity(target);
        var node = block instanceof IGridConnectedBlockEntity host ? host.getMainNode().getNode() : null;
        if (node == null || !node.isActive()) {
            source.sendFailure(Component.translatable("appliedenhancements.command.aelis.recover.invalid_target"));
            return 0;
        }
        var destination = node.getGrid().getStorageService().getInventory();
        var player = source.getPlayer();
        var action = player == null ? IActionSource.empty() : IActionSource.ofPlayer(player);
        return switch (AelisOrderStore.get(level).refund(ticket, destination, action)) {
            case NOT_FOUND -> {
                source.sendFailure(Component.translatable("appliedenhancements.command.aelis.recover.not_found", ticket.toString()));
                yield 0;
            }
            case COMPLETE -> {
                source.sendSuccess(() -> Component.translatable("appliedenhancements.command.aelis.recover.complete", ticket.toString()), true);
                yield 1;
            }
            case REMAINDER -> {
                source.sendSuccess(() -> Component.translatable("appliedenhancements.command.aelis.recover.remainder", ticket.toString()), true);
                yield 1;
            }
        };
    }

    private static int reportPlannerState(CommandSourceStack source, boolean broadcast) {
        boolean enabled = AelisPlannerControlApi.isEnabled();
        source.sendSuccess(() -> Component.translatable(enabled ? "appliedenhancements.command.aelis.enabled"
                : "appliedenhancements.command.aelis.disabled"), broadcast);
        return enabled ? 1 : 0;
    }

    private void commonSetup(final FMLCommonSetupEvent event) {
        event.enqueueWork(AelisSmartCycleBatchProvider::registerOmniAdapters);
    }

    public static net.minecraft.resources.ResourceLocation id(String path) {
        return net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(MODID, path);
    }

    private void registerPayloads(final RegisterPayloadHandlersEvent event) {
        final PayloadRegistrar registrar = event.registrar("13");
        NetworkHandler.register(registrar);
        registrar.optional().playToClient(GridPlanningMenuPayload.TYPE, GridPlanningMenuPayload.STREAM_CODEC, GridPlanningMenuPayload::handle);
        ServerConfigSyncPayload.register(registrar);
        CraftingCalculationProgressPayload.register(registrar);
        CraftingCalculationPathPayload.register(registrar);
    }
}
