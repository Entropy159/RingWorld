package dev.ringworld.client;

import dev.entropy159.lib.client.config.ClientConfig;
import dev.entropy159.lib.config.Config;
import dev.entropy159.lib.config.PerDimensionConfig;
import dev.kikugie.fletching_table.fabric.Entrypoint;
import dev.ringworld.client.compat.DhAtlasSupport;
import dev.ringworld.client.config.RingWorldClientConfig;
import dev.ringworld.client.render.RingSurfaceGpu;
import dev.ringworld.client.render.RingSurfaceTextureRenderer;
import dev.ringworld.config.RingWorldConfig;
import dev.ringworld.net.*;
import dev.ringworld.world.RingLayoutFingerprint;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;

/**
 * Client entrypoint. Rendering and pose mixins consume ClientRingState.
 */
@Entrypoint
public final class RingWorldClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        Config.register(new RingWorldClientConfig());

        DhAtlasSupport.initialize(FabricLoader.getInstance().isModLoaded("distanthorizons"));
        RenderPipelines.register(RingSurfaceGpu.pipeline());
        for (var pipeline : RingSurfaceTextureRenderer.extraPipelines()) RenderPipelines.register(pipeline);

        ClientPlayNetworking.registerGlobalReceiver(RingConfigPacket.TYPE, (payload, context) -> context.client().execute(() -> {
            PerDimensionConfig.apply(RingWorldConfig.class, payload.config(), payload.dimension());
            var config = ClientRingState.config();
            clearSession();
            if (config == null) {
                return;
            }
            ClientConfig.onSyncPerDimension(config, payload.dimension());
            long fingerprint = RingLayoutFingerprint.compute(config, payload.seed());
            if (fingerprint != payload.fingerprint()) {
                var handler = context.client().getConnection();
                if (handler != null) {
                    handler.getConnection().disconnect(Component.literal("RingWorld layout fingerprint mismatch."));
                }
                return;
            }
            ClientRingState.set(payload.dimension(), payload.seed(), fingerprint);
        }));
        ClientPlayNetworking.registerGlobalReceiver(RingTerrainAtlasMetadataPayload.TYPE, (payload, context) -> context.client().execute(() -> ClientRingState.installTerrainAtlas(payload, cacheComplete -> {
            if (!ClientPlayNetworking.canSend(RingTerrainAtlasRequestPayload.TYPE)) {
                var handler = context.client().getConnection();
                if (handler != null) {
                    handler.getConnection().disconnect(Component.literal("Server RingWorld terrain-atlas protocol is missing or out of date."));
                }
                return;
            }
            if (RingWorldClientConfig.get().fullAtlas()) {
                ClientPlayNetworking.send(new RingTerrainAtlasRequestPayload(payload.dimension(), payload.worldHash(), ClientRingState.terrainAtlasDurableRevision(), cacheComplete, payload.contentFingerprint()));
            }
        })));
        ClientPlayNetworking.registerGlobalReceiver(RingTerrainAtlasTilePayload.TYPE, (payload, context) -> context.client().execute(() -> {
            if (RingWorldClientConfig.get().fullAtlas()) {
                ClientRingState.applyTerrainAtlasTile(payload.worldHash(), payload.tileX(), payload.tileZ(), payload.data());
            }
        }));
        ClientPlayNetworking.registerGlobalReceiver(RingTerrainAtlasRevisionPayload.TYPE, (payload, context) -> context.client().execute(() -> {
            if (RingWorldClientConfig.get().fullAtlas()) {
                ClientRingState.commitTerrainAtlasRevision(payload.worldHash(), payload.revision());
            }
        }));
        ClientPlayNetworking.registerGlobalReceiver(RingTerrainPreviewPayload.TYPE, (payload, context) -> context.client().execute(() -> {
            if (RingWorldClientConfig.get().enableAtlas()) {
                ClientRingState.installTerrainPreview(payload);
            }
        }));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(RingWorldClient::clearSession));

        ClientTickEvents.END_CLIENT_TICK.register(RingAtlasPerformanceFeedback::tick);
    }

    public static void clearSession() {
        RingSurfaceTextureRenderer.clear();
        RingDistortionTuning.clearSession();
        ClientRingState.clear();
    }
}
