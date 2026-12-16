package com.appliedenhancements.network;

import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * Handles network packet registration for Applied Enhancements.
 */
public final class NetworkHandler {
    private NetworkHandler() {
    }

    public static void register(PayloadRegistrar registrar) {
        registrar.playBidirectional(ExactCraftingAmountPayload.TYPE, ExactCraftingAmountPayload.STREAM_CODEC,
                ExactCraftingAmountPayload::handle);
        registrar.playToServer(AelisPlanGraphRequest.TYPE, AelisPlanGraphRequest.STREAM_CODEC, AelisPlanGraphRequest::handle);
        registrar.playToClient(AelisPlanGraphPayload.TYPE, AelisPlanGraphPayload.STREAM_CODEC, AelisPlanGraphPayload::handle);
        registrar.optional().playToClient(AelisPlanGraphPayload.Part.TYPE, AelisPlanGraphPayload.Part.STREAM_CODEC,
                AelisPlanGraphPayload.Part::handle);
        registrar.optional().playToClient(AelisCyclePreviewPayload.TYPE, AelisCyclePreviewPayload.STREAM_CODEC,
                AelisCyclePreviewPayload::handle);
        registrar.playToServer(ForceCraftingStartPayload.TYPE, ForceCraftingStartPayload.STREAM_CODEC,
                ForceCraftingStartPayload::handle);
        registrar.playToServer(
                PatternBatchMovePayload.TYPE,
                PatternBatchMovePayload.STREAM_CODEC,
                PatternBatchMovePayload::handle
        );
        registrar.playToServer(
                NetworkItemExtractPayload.TYPE,
                NetworkItemExtractPayload.STREAM_CODEC,
                NetworkItemExtractPayload::handle
        );
    }
}
