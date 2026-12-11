package dev.ringworld.client;

import com.mojang.brigadier.arguments.FloatArgumentType;
import dev.kikugie.fletching_table.fabric.Entrypoint;
import dev.ringworld.client.compat.DhAtlasSupport;
import dev.ringworld.client.render.RingSurfaceTextureRenderer;
import dev.ringworld.net.*;
import dev.ringworld.world.RingGeometry;
import dev.ringworld.world.RingLodCommandSuggestions;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;

/**
 * Client entrypoint. Rendering and pose mixins consume ClientRingState.
 */
@Entrypoint
public final class RingWorldClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        DhAtlasSupport.initialize(FabricLoader.getInstance().isModLoaded("distanthorizons"));
        RenderPipelines.register(RingSurfaceTextureRenderer.pipeline());
        for (var pipeline : RingSurfaceTextureRenderer.extraPipelines()) RenderPipelines.register(pipeline);
        registerAtlasLightCommand();
        ClientRingState.configureCacheDirectory(FabricLoader.getInstance().getGameDir().resolve("ringworld-cache"));
        ClientPlayNetworking.registerGlobalReceiver(RingSettingsPayload.TYPE, (payload, context) -> context.client().execute(() -> {
            if (payload.formatVersion() != dev.ringworld.world.RingWorldSettings.FORMAT_VERSION) {
                var handler = context.client().getConnection();
                if (handler != null) {
                    handler.getConnection().disconnect(Component.literal("Incompatible RingWorld format: server=" + payload.formatVersion() + ", client=" + dev.ringworld.world.RingWorldSettings.FORMAT_VERSION));
                }
                return;
            }
            // A SkyRenderer instance survives the trip back through
            // the menus. Destroy the previous world's static GPU ring
            // before installing another session, even when both worlds
            // happen to use identical dimensions.
            if (!RingSettingsHandshake.hasMatchingPayloadFingerprint(payload)) {
                var handler = context.client().getConnection();
                if (handler != null) {
                    handler.getConnection().disconnect(Component.literal("RingWorld layout fingerprint mismatch."));
                }
                return;
            }
            long fingerprint = RingSettingsHandshake.fingerprintFor(payload);
            if (!ClientPlayNetworking.canSend(RingSettingsAckPayload.TYPE) || !ClientPlayNetworking.canSend(RingTerrainAtlasRequestPayload.TYPE) || !ClientPlayNetworking.canSend(RingAtlasPregenerationStatusRequestPayload.TYPE) || !ClientPlayNetworking.canSend(RingAtlasPregenerationControlPayload.TYPE) || !ClientPlayNetworking.canSend(dev.ringworld.net.RingBuildingControlPayload.TYPE)) {
                var handler = context.client().getConnection();
                if (handler != null) {
                    handler.getConnection().disconnect(Component.literal("Server RingWorld feature channels are missing or out of date."));
                }
                return;
            }
            RingWorldClientSession.clear();
            ClientRingState.set(new RingGeometry(payload.width(), payload.circumference()), payload.dimension(), payload.wallHeight(), payload.surfaceReferenceY(), payload.terrainNoiseMapping(), payload.wallStyle(), payload.skyProfile(), payload.generationSettings(), payload.seed(), payload.formatVersion(), fingerprint);
            ClientPlayNetworking.send(RingSettingsHandshake.acknowledgementFor(payload));
        }));
        ClientPlayNetworking.registerGlobalReceiver(RingBuildingSettingsPayload.TYPE, (payload, context) -> context.client().execute(() -> ClientRingState.setBuildingSettings(payload)));
        ClientPlayNetworking.registerGlobalReceiver(RingSkyProfilePayload.TYPE, (payload, context) -> context.client().execute(() -> {
            try {
                ClientRingState.setSkyProfile(payload.profile());
            } catch (IllegalArgumentException exception) {
                var handler = context.client().getConnection();
                if (handler != null) {
                    handler.getConnection().disconnect(Component.literal("Invalid RingWorld sky profile from server."));
                }
            }
        }));
        ClientPlayNetworking.registerGlobalReceiver(RingTerrainAtlasMetadataPayload.TYPE, (payload, context) -> context.client().execute(() -> ClientRingState.installTerrainAtlas(payload, cacheComplete -> {
            // This short-lived capture validates live object/terrain
            // alignment and intentionally does not download the LOD
            // atlas while its two frames are settling.
            if (!ClientPlayNetworking.canSend(RingTerrainAtlasRequestPayload.TYPE)) {
                var handler = context.client().getConnection();
                if (handler != null) {
                    handler.getConnection().disconnect(Component.literal("Server RingWorld terrain-atlas protocol is missing or out of date."));
                }
                return;
            }
            ClientPlayNetworking.send(new RingTerrainAtlasRequestPayload(payload.dimension(), payload.worldHash(), ClientRingState.terrainAtlasDurableRevision(), cacheComplete, payload.contentFingerprint()));
        })));
        ClientPlayNetworking.registerGlobalReceiver(RingTerrainAtlasTilePayload.TYPE, (payload, context) -> context.client().execute(() -> ClientRingState.applyTerrainAtlasTile(payload.worldHash(), payload.tileX(), payload.tileZ(), payload.data())));
        ClientPlayNetworking.registerGlobalReceiver(RingTerrainAtlasRevisionPayload.TYPE, (payload, context) -> context.client().execute(() -> ClientRingState.commitTerrainAtlasRevision(payload.worldHash(), payload.revision())));
        ClientPlayNetworking.registerGlobalReceiver(RingTerrainPreviewPayload.TYPE, (payload, context) -> context.client().execute(() -> ClientRingState.installTerrainPreview(payload)));
        ClientPlayNetworking.registerGlobalReceiver(RingAtlasPregenerationStatusPayload.TYPE, (payload, context) -> context.client().execute(() -> AtlasPregenerationClientState.install(context.client(), payload)));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) ->
                // Fabric may fire this callback on Netty's local I/O thread.
                // Cache saves and GPU teardown must stay on the client thread;
                // otherwise disconnect can race the normal teardown mixin's
                // final atlas save over the same temporary file.
                client.execute(RingWorldClientSession::clear));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            RingAtlasPerformanceFeedback.tick(client);
            if (client.getConnection() != null && ClientCommands.getActiveDispatcher() != null) {
                RingLodCommandSuggestions.ensurePresent(client.getConnection().getCommands());
            }
            if (client.player != null) ClientRingState.updateCameraPosition(client.player.getX());
        });
    }

    private static void registerAtlasLightCommand() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            // Forward every /ringworld sub-command the client doesn't own to the server
            // (experiment fix, 2026-11-22). Fabric runs client commands first and, when the
            // root "ringworld" matches but the next word is not a client literal, reports
            // "Incorrect argument for command" (dispatcherUnknownArgument is not one of the
            // exceptions it passes through) instead of sending the command on, so every
            // server-side /ringworld command (sky, sun, daycycle, atlas, ...) failed from a
            // Fabric client. Brigadier prefers a matching literal, so client sub-commands
            // still run locally; anything else lands here and goes to the server unchanged.
            dispatcher.register(ClientCommands.literal("ringworld").then(ClientCommands.argument("server_command", com.mojang.brigadier.arguments.StringArgumentType.greedyString()).executes(context -> {
                var connection = Minecraft.getInstance().getConnection();
                if (connection == null) return 0;
                // Send the packet directly: ClientPacketListener.sendCommand is
                // hooked by Fabric to run client commands first, which re-entered
                // this node forever (StackOverflowError, 2026-11-22). RingWorld's
                // server commands take no signable message arguments, so the
                // unsigned packet is what vanilla itself would send.
                connection.send(new net.minecraft.network.protocol.game.ServerboundChatCommandPacket("ringworld " + com.mojang.brigadier.arguments.StringArgumentType.getString(context, "server_command")));
                return 1;
            })));
            dispatcher.register(ClientCommands.literal("ringworld").then(dev.ringworld.world.RingLodCommandSuggestions.shaderSupport(context -> {
                context.getSource().sendFeedback(Component.literal(dev.ringworld.client.RingShaderSupport.summary()));
                return 1;
            }, context -> {
                context.getSource().sendFeedback(Component.literal(dev.ringworld.client.RingShaderSupport.select(true)));
                return 1;
            }, context -> {
                context.getSource().sendFeedback(Component.literal(dev.ringworld.client.RingShaderSupport.select(false)));
                return 1;
            })));
            dispatcher.register(ClientCommands.literal("ringworld").then(dev.ringworld.world.RingLodCommandSuggestions.atlasContrast((source, value) -> {
                String message = dev.ringworld.client.RingAtlasContrast.command(value);
                source.sendFeedback(Component.literal(message));
                return 1;
            })));
            var distortion = ClientCommands.literal("distortion").executes(context -> {
                String message = dev.ringworld.client.RingDistortionTuning.summary();
                context.getSource().sendFeedback(Component.literal(message));
                return 1;
            });
            for (String action : new String[]{"on", "off", "show"}) {
                distortion.then(ClientCommands.literal(action).executes(context -> {
                    String message = action.equals("show") ? dev.ringworld.client.RingDistortionTuning.summary() : dev.ringworld.client.RingDistortionTuning.select(action.equals("on"));
                    context.getSource().sendFeedback(Component.literal(message));
                    return 1;
                }));
            }
            distortion.then(ClientCommands.literal("distance").then(ClientCommands.argument("chunks", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 8)).executes(context -> {
                String message = dev.ringworld.client.RingDistortionTuning.distance(com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, "chunks"));
                context.getSource().sendFeedback(Component.literal(message));
                return 1;
            })));
            dispatcher.register(ClientCommands.literal("ringworld").then(distortion));
            var lod = ClientCommands.literal("lod").executes(context -> {
                String message = dev.ringworld.client.RingClientLodTuning.summary();
                context.getSource().sendFeedback(Component.literal(message));
                return 1;
            });
            lod.then(dev.ringworld.world.RingLodCommandSuggestions.band(context -> {
                String message = dev.ringworld.client.RingClientLodTuning.band(null);
                context.getSource().sendFeedback(Component.literal(message));
                return 1;
            }, context -> {
                String message = dev.ringworld.client.RingClientLodTuning.band(FloatArgumentType.getFloat(context, "width"));
                context.getSource().sendFeedback(Component.literal(message));
                return 1;
            }));
            lod.then(ClientCommands.literal("show").executes(context -> {
                String message = dev.ringworld.client.RingClientLodTuning.summary();
                context.getSource().sendFeedback(Component.literal(message));
                return 1;
            }));
            lod.then(ClientCommands.literal("reset").executes(context -> {
                String message = dev.ringworld.client.RingClientLodTuning.select(null);
                context.getSource().sendFeedback(Component.literal(message));
                return 1;
            }));
            for (var quality : dev.ringworld.world.RingLodQuality.values()) {
                lod.then(ClientCommands.literal(quality.command()).executes(context -> {
                    String message = dev.ringworld.client.RingClientLodTuning.select(quality);
                    context.getSource().sendFeedback(Component.literal(message));
                    return 1;
                }));
            }
            dispatcher.register(ClientCommands.literal("ringworld").then(lod));
            // The client root must explicitly forward server-owned building commands.
            var outside = ClientCommands.literal("outside");
            for (String operation : new String[]{"on", "off", "show"}) {
                outside.then(ClientCommands.literal(operation).executes(context -> {
                    var connection = Minecraft.getInstance().getConnection();
                    if (connection == null) return 0;
                    connection.send(new net.minecraft.network.protocol.game.ServerboundChatCommandPacket(context.getInput()));
                    return 1;
                }));
            }
            dispatcher.register(ClientCommands.literal("ringworld").then(ClientCommands.literal("building").then(outside)));

            var falloff = ClientCommands.argument("falloff", FloatArgumentType.floatArg(dev.ringworld.world.RingAtlasLightProfile.MIN_FALLOFF, dev.ringworld.world.RingAtlasLightProfile.MAX_FALLOFF)).executes(context -> setGamma(context.getSource(), FloatArgumentType.getFloat(context, "falloff"), dev.ringworld.world.RingAtlasLightProfile.DEFAULT_GAMMA_PEAK));
            falloff.then(ClientCommands.argument("peak", FloatArgumentType.floatArg(dev.ringworld.world.RingAtlasLightProfile.MIN_PEAK, dev.ringworld.world.RingAtlasLightProfile.MAX_PEAK)).executes(context -> setGamma(context.getSource(), FloatArgumentType.getFloat(context, "falloff"), FloatArgumentType.getFloat(context, "peak"))));
            var ringLights = ClientCommands.literal("ringlights").executes(context -> showAtlasLight(context.getSource())).then(ClientCommands.literal("show").executes(context -> showAtlasLight(context.getSource()))).then(ClientCommands.literal("reset").executes(context -> {
                var profile = RingAtlasLightTuning.reset();
                context.getSource().sendFeedback(Component.literal("Ring Atlas light: " + profile.summary()));
                return 1;
            })).then(falloff);
            dispatcher.register(ClientCommands.literal("ringworld").then(ringLights));
        });
    }

    private static int showAtlasLight(FabricClientCommandSource source) {
        source.sendFeedback(Component.literal("Ring Atlas light: " + RingAtlasLightTuning.profile().summary()));
        return 1;
    }

    private static int setGamma(FabricClientCommandSource source, float falloff, float peak) {
        var profile = RingAtlasLightTuning.useGamma(falloff, peak);
        source.sendFeedback(Component.literal("Ring Atlas light: " + profile.summary()));
        return 1;
    }
}
