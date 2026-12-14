package dev.ringworld.net;

import dev.ringworld.server.atlas.RingTerrainAtlasServer;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

/**
 * Performs the mandatory client-mod handshake and ships immutable settings.
 */
public final class RingWorldNetworking {
    public static void registerPayloads() {
        PayloadTypeRegistry.clientboundPlay().register(RingConfigPacket.TYPE, RingConfigPacket.STREAM_CODEC);
        PayloadTypeRegistry.clientboundPlay().register(RingTerrainAtlasMetadataPayload.TYPE, RingTerrainAtlasMetadataPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(RingTerrainAtlasTilePayload.TYPE, RingTerrainAtlasTilePayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(RingTerrainAtlasRevisionPayload.TYPE, RingTerrainAtlasRevisionPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(RingTerrainPreviewPayload.TYPE, RingTerrainPreviewPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(RingTerrainAtlasRequestPayload.TYPE, RingTerrainAtlasRequestPayload.CODEC);
    }

    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(RingTerrainAtlasRequestPayload.TYPE, (payload, context) -> context.server().execute(() -> {
            RingTerrainAtlasServer.requestTiles(context.player(), payload.worldHash(), payload.revision(), payload.cacheComplete(), payload.contentFingerprint());
        }));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            RingTerrainAtlasServer.clearPlayer(handler.player);
        });
    }
}
