package dev.ringworld.server;

import dev.ringworld.RingWorldMod;
import dev.ringworld.api.RingWorldApi;
import dev.ringworld.config.RingWorldConfig;
import dev.ringworld.config.WallSettings;
import dev.ringworld.world.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Server-authoritative seam and boundary behaviour.
 */
public final class RingWorldServer {
    private static final Map<ServerLevel, RingGeometry> WORLD_GEOMETRY = new IdentityHashMap<>();

    /**
     * Clears loader-neutral state after a platform level-unload callback.
     */
    public static void onLevelUnloaded(ServerLevel world) {
        WORLD_GEOMETRY.remove(world);
        if (RingWorldApi.isRingWorld(world)) {
            RingNoiseCoordinates.clearCache();
        }
    }

    /**
     * Loader-owned join callbacks call this after their own admission policy.
     */
    public static void onPlayerJoined(ServerPlayer player) {
        player.level().getServer().execute(() -> rescueEmbeddedPlayer(player));
    }

    /**
     * Installs saved geometry as soon as the constructed ServerLevel owns its
     * persistent-state manager and chunk generator. Bootstrap config is used
     * only when {@link RingWorldConfig#get(ServerLevel)} creates this world's first state.
     */
    @Nullable
    public static RingGeometry attachWorldGeometry(ServerLevel world) {
        if (!RingWorldApi.isRingWorld(world)) return null;
        RingWorldConfig settings = RingWorldConfig.get(world);
        if (settings == null) return null;
        RingGeometry geometry = settings.geometry();
        WORLD_GEOMETRY.put(world, geometry);
        attachGeneratorSettings(world, geometry, settings.wallSettings(), world.getSeed());
        return geometry;
    }

    private static void attachGeneratorSettings(ServerLevel world, RingGeometry geometry, WallSettings wallSettings, long generatorSeed) {
        ChunkGenerator generator = world.getChunkSource().getGenerator();
        var generatorState = world.getChunkSource().getGeneratorState();
        if (generator instanceof RingWorldGeneratorAccess access) {
            access.ringworld$setGeometry(geometry);
            access.ringworld$setWallHeight(wallSettings.height());
            access.ringworld$setWallStyle(wallSettings);
            access.ringworld$setGeneratorSeed(generatorSeed);
            access.ringworld$getPeriodicClimateSampler(generatorState.randomState());
        }
    }

    /**
     * Allocation-free geometry lookup for chunk and network hot paths.
     */
    public static RingGeometry geometryFor(ServerLevel world) {
        RingGeometry geometry = WORLD_GEOMETRY.get(world);
        return geometry != null ? geometry : attachWorldGeometry(world);
    }

    /**
     * Map and command targets must leave room for the wall actually saved in this world.
     */
    public static boolean canLocateStructureAt(ServerLevel world, int z) {
        RingGeometry geometry = geometryFor(world);
        ChunkGenerator generator = world.getChunkSource().getGenerator();
        int thickness;
        if (generator instanceof RingWorldGeneratorAccess access) {
            thickness = access.ringworld$getWallHeight() > 0 ? access.ringworld$getWallStyle().thickness() : 0;
        } else {
            var settings = RingWorldConfig.get(world);
            thickness = settings != null && settings.wallSettings().height() > 0 ? settings.wallSettings().thickness() : 0;
        }
        return z >= geometry.minWidthZ() + thickness && z <= geometry.maxWidthZ() - thickness;
    }

    public static void tickRingWorld(ServerLevel world) {
        if (!RingWorldApi.isRingWorld(world)) return;
        RingGeometry geometry = geometryFor(world);
        // The server owns exactly one circumference plane. Clients may keep a
        // nearby presentation image for smooth seam rendering, but no entity
        // position outside [0, C) survives the authoritative tick boundary.
        for (Entity entity : world.getAllEntities()) {
            canonicalizeEntityPosition(entity, geometry);
        }
    }

    /**
     * Folds one live server entity onto the single authoritative ring plane
     * without teleport packets, velocity changes, or camera rotation.
     *
     * @return the X shift applied to the entity
     */
    public static double canonicalizeEntityPosition(Entity entity, RingGeometry geometry) {
        if (!(entity.level() instanceof ServerLevel world) || !RingWorldApi.isRingWorld(world)) return 0.0;
        double sourceX = entity.getX();
        double canonicalX = geometry.wrapX(sourceX);
        if (canonicalX == sourceX) return 0.0;
        entity.setPos(canonicalX, entity.getY(), entity.getZ());
        double shift = canonicalX - sourceX;
        if (entity instanceof RingEntityFoldAccess access) {
            access.ringworld$onCanonicalFold(shift);
        }
        if (entity instanceof Mob mob && mob.getNavigation() instanceof RingNavigationAccess navigation) {
            navigation.ringworld$foldPath((int) Math.rint(shift));
        }
        return shift;
    }

    /**
     * A player saved while a seam-adjacent chunk was still settling can load
     * with their bounding box inside newly available terrain. Vanilla then
     * renders an apparently black world because the camera is enclosed by a
     * solid block. Validate the join pose once, and only move players whose
     * actual collision box is obstructed.
     */
    public static void rescueEmbeddedPlayer(ServerPlayer player) {
        ServerLevel world = player.level();
        if (!RingWorldApi.isRingWorld(world)) return;
        if (world.noCollision(player)) return;

        int blockX = (int) Math.floor(player.getX());
        int blockZ = (int) Math.floor(player.getZ());
        int surfaceY = world.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, blockX, blockZ);
        double targetY = Math.max(surfaceY, Math.floor(player.getY()) + 1.0);

        while (targetY < world.getMaxY() && !world.noCollision(player, player.getBoundingBox().move(0.0, targetY - player.getY(), 0.0))) {
            targetY += 1.0;
        }
        if (targetY >= world.getMaxY()) {
            RingWorldMod.LOGGER.warn("Could not find an unobstructed join pose for {} at {}, {}, {}", player.getName().getString(), player.getX(), player.getY(), player.getZ());
            return;
        }

        double sourceY = player.getY();
        player.teleportTo(world, player.getX(), targetY, player.getZ(), Set.of(), player.getYRot(), player.getXRot(), false);
        player.setDeltaMovement(Vec3.ZERO);
        RingWorldMod.LOGGER.warn("Rescued embedded player {} from y={} to y={} at x={}, z={}", player.getName().getString(), sourceY, targetY, player.getX(), player.getZ());
    }
}
