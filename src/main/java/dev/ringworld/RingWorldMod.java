package dev.ringworld;

import dev.entropy159.lib.config.PerDimensionConfig;
import dev.kikugie.fletching_table.fabric.Entrypoint;
import dev.ringworld.api.CompatIssues;
import dev.ringworld.api.RingWorldApi;
import dev.ringworld.config.RingWorldConfig;
import dev.ringworld.config.wallpattern.*;
import dev.ringworld.net.RingWorldNetworking;
import dev.ringworld.server.RingWorldServer;
import dev.ringworld.server.atlas.RingTerrainAtlasServer;
import dev.ringworld.world.wall.RingWallPattern;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Optional;

@Entrypoint
public class RingWorldMod implements ModInitializer {
    public static final String MOD_ID = /*$ mod_id*/"ringworld";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    public static final String VERSION = /*$ mod_version*/"1.0.0";
    public static final String MINECRAFT = /*$ minecraft*/"26.3";

    @Override
    public void onInitialize() {
        RingWallPattern.addPattern(new ClusteredWallPattern());
        RingWallPattern.addPattern(new EngineeredWallPattern());
        RingWallPattern.addPattern(new GradientWallPattern());
        RingWallPattern.addPattern(new HybridWallPattern());
        RingWallPattern.addPattern(new MasonryWallPattern());
        RingWallPattern.addPattern(new PanelWallPattern());
        RingWallPattern.addPattern(new StrataWallPattern());

        PerDimensionConfig.registerDefault(new RingWorldConfig());

        CompatIssues.check();
        RingWorldNetworking.registerPayloads();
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
        ServerPlayerEvents.JOIN.register(player -> {
            Optional.ofNullable(RingWorldConfig.get(player.level())).ifPresent(config -> config.sync(player));
        });
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, from, to) -> {
            Optional.ofNullable(RingWorldConfig.get(player.level())).ifPresent(config -> config.sync(player));
        });
        RingWorldNetworking.registerServer();
    }

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(MOD_ID, path);
    }
}
