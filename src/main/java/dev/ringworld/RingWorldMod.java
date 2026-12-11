package dev.ringworld;

import dev.kikugie.fletching_table.fabric.Entrypoint;
import dev.ringworld.api.RingCompatibilityContract;
import dev.ringworld.api.RingWorldApi;
import dev.ringworld.net.RingWorldNetworking;
import dev.ringworld.server.RingTerrainAtlasServer;
import dev.ringworld.server.RingWorldServer;
import dev.ringworld.world.RingWorldConfig;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Entrypoint
public class RingWorldMod implements ModInitializer {
    public static final String MOD_ID = /*$ mod_id*/"ringworld";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    public static final String VERSION = /*$ mod_version*/"1.0.0";
    public static final String MINECRAFT = /*$ minecraft*/"26.3";

    @Override
    public void onInitialize() {
        RingWorldConfig.configureDirectory(FabricLoader.getInstance().getConfigDir());
        logLoadedConflicts();
        RingWorldConfig.load();
        RingWorldNetworking.registerPayloads();
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> RingTerrainAtlasServer.registerCommands(dispatcher));
        ServerTickEvents.END_LEVEL_TICK.register(world -> {
            RingWorldServer.tickRingWorld(world);
            if (RingWorldApi.isRingWorld(world)) RingTerrainAtlasServer.tick(world);
        });
        ServerChunkEvents.CHUNK_LOAD.register((world, chunk, generated) -> {
            if (!RingWorldApi.isRingWorld(world)) return;
            RingTerrainAtlasServer.captureLoadedChunk(world, chunk);
        });
        ServerLevelEvents.LOAD.register((server, world) -> {
            RingWorldServer.attachWorldGeometry(world);
            if (RingWorldApi.isRingWorld(world)) {
                RingTerrainAtlasServer.load(world);
            }
        });
        ServerLevelEvents.UNLOAD.register((server, world) -> {
            RingTerrainAtlasServer.unload(world);
            RingWorldServer.onLevelUnloaded(world);
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            RingWorldServer.onPlayerJoined(handler.player);
        });
        RingWorldNetworking.registerServer();
    }

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(MOD_ID, path);
    }

    public static void logLoadedConflicts() {
        var loadedModIds = FabricLoader.getInstance().getAllMods().stream().map(container -> container.getMetadata().getId()).toList();
        for (var conflict : RingCompatibilityContract.findLoadedConflicts(loadedModIds)) {
            if (conflict.area() == RingCompatibilityContract.Area.SHADERS) {
                LOGGER.warn("RingWorld shader compatibility with {} ({}): {}.", conflict.displayName(), conflict.modId(), conflict.reason());
            } else {
                LOGGER.error("Unsupported RingWorld combination detected: {} ({}): {}. " + "Remove it before reporting RingWorld rendering or topology defects.", conflict.displayName(), conflict.modId(), conflict.reason());
            }
        }
    }
}
