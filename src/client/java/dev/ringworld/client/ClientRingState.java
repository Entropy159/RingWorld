package dev.ringworld.client;

import dev.entropy159.lib.client.config.ClientConfig;
import dev.ringworld.RingWorldMod;
import dev.ringworld.api.RingAxis;
import dev.ringworld.api.RingWorldApi;
import dev.ringworld.config.RingWorldConfig;
import dev.ringworld.net.RingTerrainAtlasMetadataPayload;
import dev.ringworld.net.RingTerrainAtlasRequestPayload;
import dev.ringworld.net.RingTerrainPreviewPayload;
import dev.ringworld.server.RingAtlasPregenerationService;
import dev.ringworld.world.RingGeometry;
import dev.ringworld.world.RingTerrainPreview;
import dev.ringworld.world.RingTerrainPreviewStage;
import dev.ringworld.world.RingAtlasCacheWriter;
import dev.ringworld.world.RingTerrainAtlas;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Client copy of the immutable settings received during login.
 */
public final class ClientRingState {
    private static volatile ResourceKey<Level> dimension;
    private static volatile long generatorSeed;
    private static volatile long layoutFingerprint;
    @Nullable
    private static volatile RingTerrainAtlas terrainAtlas;
    @Nullable
    private static volatile RingTerrainAtlas pendingAtlasInstall;
    @Nullable
    private static RingAtlasRepair pendingRepair;
    @Nullable
    private static volatile RingTerrainPreview terrainPreview;
    private static volatile int terrainPreviewStage = -1;
    private static volatile long serverAtlasWorldHash;
    private static volatile boolean hasServerAtlasWorldHash;
    @Nullable
    private static Path terrainAtlasCachePath;
    private static int terrainAtlasRevision;
    private static final RingAtlasCachePolicy CACHE_POLICY = new RingAtlasCachePolicy();
    private static boolean terrainAtlasPendingRender;
    private static long lastTerrainAtlasPublishMillis;
    private static long terrainAtlasPendingSinceMillis;
    private static long lastTerrainAtlasChangeMillis;
    private static final Path cacheDirectory = FabricLoader.getInstance().getGameDir().resolve("ringworld-cache");
    private static final RingAtlasCacheWriter CACHE_WRITER = new RingAtlasCacheWriter();
    private static CompletableFuture<Void> terrainAtlasSave;

    static {
        RingAxis.installClientGeometry(level -> level instanceof ClientLevel clientLevel ? geometry(clientLevel) : null);
    }

    public static void set(ResourceKey<Level> newDimension, long newGeneratorSeed, long newLayoutFingerprint) {
        dimension = newDimension;
        generatorSeed = newGeneratorSeed;
        layoutFingerprint = newLayoutFingerprint;
        terrainAtlas = null;
        pendingRepair = null;
        pendingAtlasInstall = null;
        terrainPreview = null;
        terrainPreviewStage = -1;
        serverAtlasWorldHash = 0L;
        hasServerAtlasWorldHash = false;
        terrainAtlasCachePath = null;
        terrainAtlasSave = null;
        terrainAtlasRevision++;
        CACHE_POLICY.reset(false);
        terrainAtlasPendingRender = false;
        terrainAtlasPendingSinceMillis = 0L;
        lastTerrainAtlasChangeMillis = 0L;
        lastTerrainAtlasPublishMillis = 0L;
    }

    /**
     * The same offset seed places a dripstone model and its hitbox on every X image.
     */
    public static BlockPos dripstoneOffsetPosition(BlockState state, BlockPos position) {
        if (!state.is(Blocks.POINTED_DRIPSTONE)) return position;
        RingGeometry ring = geometry();
        if (ring == null) return position;
        int x = ring.wrapBlockX(position.getX());
        return x == position.getX() ? position : new BlockPos(x, position.getY(), position.getZ());
    }

    @Nullable
    public static RingWorldConfig config() {
        return RingWorldApi.isRingWorld(Minecraft.getInstance().level) ? ClientConfig.getCurrent(RingWorldConfig.class) : null;
    }

    @Nullable
    public static RingGeometry geometry() {
        return geometry(Minecraft.getInstance().level);
    }

    @Nullable
    public static RingGeometry geometry(@Nullable ClientLevel world) {
        var config = config();
        return config != null && RingWorldApi.isRingWorld(world) ? config.geometry() : null;
    }

    public static long generatorSeed() {
        return generatorSeed;
    }

    public static long layoutFingerprint() {
        return layoutFingerprint;
    }

    private static final ExecutorService CACHE_READER = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("RingWorld Atlas cache reader").factory());

    /**
     * Accept previews immediately. Request tiles once this session's cache check finishes.
     */
    public static void installTerrainAtlas(RingTerrainAtlasMetadataPayload metadata, Consumer<RingTerrainAtlasRequestPayload> requestTiles) {
        RingGeometry current = geometry();
        if (current == null) return;
        if (!metadata.matches(current)) {
            RingWorldMod.LOGGER.warn("Server RingWorld terrain atlas dimensions do not match ring geometry");
            return;
        }
        var empty = new RingTerrainAtlas(current, metadata.dimension(), metadata.worldHash(), metadata.sampleStep());
        ResourceKey<Level> newDimension = metadata.dimension();
        Path cache = cacheDirectory.resolve("terrain-" + newDimension.identifier().toLanguageKey() + "-" + Long.toUnsignedString(metadata.worldHash(), 16) + ".rwat.gz");
        terrainAtlas = null;
        pendingRepair = null;
        pendingAtlasInstall = empty;
        serverAtlasWorldHash = metadata.worldHash();
        hasServerAtlasWorldHash = true;
        terrainAtlasCachePath = cache;
        terrainAtlasSave = null;
        terrainAtlasRevision++;
        CACHE_POLICY.reset(false);
        terrainAtlasPendingRender = false;
        lastTerrainAtlasChangeMillis = 0L;
        lastTerrainAtlasPublishMillis = 0L;
        var client = Minecraft.getInstance();
        var connection = client.getConnection();
        var server = client.getSingleplayerServer();
        var local = java.util.concurrent.CompletableFuture.<RingTerrainAtlas>completedFuture(null);
        if (server != null && connection != null && connection.getConnection().isMemoryConnection()
                && metadata.complete() && metadata.presentCells() == empty.cellCount()) {
            // The server thread owns the live Atlas. Do not wait on it from the
            // render thread, or hold up a normal join if it is paused or closing.
            try {
                local = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                    if (pendingAtlasInstall != empty) return null;
                    var overworld = server.getLevel(Level.OVERWORLD);
                    if (overworld == null) return null;
                    var atlas = RingAtlasPregenerationService.atlas(overworld);
                    return atlas.snapshotIfMatching(current, metadata.worldHash(), metadata.revision(),
                            metadata.sampleStep(), metadata.contentFingerprint()).orElse(null);
                }, server).completeOnTimeout(null, 1, java.util.concurrent.TimeUnit.SECONDS)
                        .exceptionally(error -> {
                            RingWorldMod.LOGGER.debug("Local Atlas unavailable, checking client cache", error);
                            return null;
                        });
            } catch (java.util.concurrent.RejectedExecutionException ignored) {
                // A server shutting down may no longer be accepting work.
            }
        }
        local.thenAcceptAsync(snapshot -> {
            if (pendingAtlasInstall != empty) return;
            RingTerrainAtlas result = snapshot != null ? snapshot : readAtlasCache(cache, empty, metadata);
            client.execute(() -> {
                if (pendingAtlasInstall != empty || client.getConnection() != connection
                        || client.getSingleplayerServer() != server) return;
                pendingAtlasInstall = null;
                boolean repair = result.isComplete() && result.revision() < metadata.revision();
                terrainAtlas = repair ? empty : result;
                pendingRepair = repair ? new RingAtlasRepair(metadata, result, requestTiles) : null;
                CACHE_POLICY.reset(metadata.complete() && !terrainAtlas.isComplete());
                terrainAtlasRevision++;
                RingWorldMod.LOGGER.info("RingWorld terrain atlas ready: {}/{} cached cells ({}%, {})",
                        terrainAtlas.presentCount(), terrainAtlas.cellCount(), Math.round(terrainAtlas.completion() * 1000.0) / 10.0,
                        snapshot != null ? "integrated snapshot" : repair ? "checking prior cache"
                                : result == empty ? "tile stream" : "disk");
                // Even a local hit must subscribe. The server verifies the
                // revision and fingerprint again and streams any intervening edits.
                requestTiles.accept(new RingTerrainAtlasRequestPayload(metadata.worldHash(), result.revision(),
                        result.isComplete(), result.isComplete() ? result.contentFingerprint() : metadata.contentFingerprint()));
            });
        }, CACHE_READER);
    }

    private static RingTerrainAtlas readAtlasCache(Path cache, RingTerrainAtlas empty,
                                                   RingTerrainAtlasMetadataPayload metadata) {
        try {
            if (Files.exists(cache)) {
                if (metadata.complete() && metadata.presentCells() == empty.cellCount()
                        && empty.estimatedMemoryBytes() <= Runtime.getRuntime().maxMemory() / 8) {
                    return RingTerrainAtlas.loadJoinCandidate(cache, empty.geometry(), metadata.worldHash(),
                            metadata.revision(), metadata.sampleStep(), metadata.contentFingerprint()).orElse(empty);
                }
                return RingTerrainAtlas.loadMatchingCache(cache, empty.geometry(), metadata.worldHash(),
                        metadata.revision(), metadata.sampleStep(), metadata.contentFingerprint()).orElse(empty);
            }
        } catch (IOException exception) {
            RingWorldMod.LOGGER.warn("Ignoring invalid client RingWorld terrain cache {}", cache, exception);
        }
        return empty;
    }

    public static void applyTerrainAtlasTile(long worldHash, int tileX, int tileZ, byte[] data) {
        RingTerrainAtlas atlas = terrainAtlas;
        if (atlas == null || atlas.worldHash() != worldHash) return;
        try {
            boolean wasComplete = atlas.isComplete();
            boolean changed = atlas.applyTile(tileX, tileZ, data);
            if (pendingRepair != null) {
                if (atlas.isComplete()) pendingRepair = null;
                else pendingRepair.received(tileX, tileZ, data);
            }
            if (!changed) return;
            boolean becameComplete = !wasComplete && atlas.isComplete();
            CACHE_POLICY.markDirty();
            long now = System.currentTimeMillis();
            if (!terrainAtlasPendingRender) terrainAtlasPendingSinceMillis = now;
            terrainAtlasPendingRender = true;
            lastTerrainAtlasChangeMillis = now;
            // Force the first complete surface immediately. Later updates to
            // an already-complete atlas use the normal coalescing windows so
            // a dirty-tile burst cannot rebuild the full texture and mesh for
            // every packet.
            saveTerrainAtlasIfDue(becameComplete);
            if (becameComplete) {
                RingWorldMod.LOGGER.info("RingWorld terrain atlas download complete: {} cells", atlas.presentCount());
            }
        } catch (IOException | IndexOutOfBoundsException exception) {
            RingWorldMod.LOGGER.warn("Rejected invalid RingWorld terrain atlas tile {},{}", tileX, tileZ, exception);
        }
    }

    /**
     * Accepts an ordered server tile batch and schedules its cache checkpoint.
     */
    public static void commitTerrainAtlasRevision(long worldHash, long revision) {
        RingTerrainAtlas atlas = terrainAtlas;
        if (atlas == null || atlas.worldHash() != worldHash) return;
        try {
            if (!atlas.isComplete() && pendingRepair != null && revision >= 0L) {
                RingAtlasRepair repair = pendingRepair;
                pendingRepair = null;
                atlas = repair.finish(revision);
                if (atlas == null) {
                    RingWorldMod.LOGGER.info("Atlas changed during cache repair, requesting the complete stream");
                    return;
                }
                terrainAtlas = atlas;
                terrainAtlasPendingRender = true;
                publishTerrainAtlasIfDue(true);
                RingWorldMod.LOGGER.info("Verified repaired RingWorld terrain atlas at revision {}", revision);
            }
            if (!atlas.isComplete() || (revision >= 0L && revision < atlas.revision())) return;
            boolean firstCommit = CACHE_POLICY.waitingForCommit();
            if (!atlas.commitRevision(revision) && !firstCommit) return;
            CACHE_POLICY.committed();
            // Changed tiles already request a visual publication. A revision
            // commit is a durable transaction marker, not a texture change;
            // forcing another render generation here rebuilt an identical
            // complete-ring texture after every tile batch.
            saveTerrainAtlasCacheIfDue(firstCommit);
            RingWorldMod.LOGGER.info("RingWorld terrain atlas revision {} committed", revision);
        } catch (IOException exception) {
            RingWorldMod.LOGGER.warn("Rejected invalid RingWorld terrain atlas revision {}", revision, exception);
        }
    }

    @Nullable
    public static RingTerrainAtlas terrainAtlas() {
        return terrainAtlas;
    }

    @Nullable
    public static RingTerrainPreview terrainPreview() {
        return terrainPreview;
    }

    public static int terrainPreviewStage() {
        return terrainPreviewStage;
    }

    public static void installTerrainPreview(RingTerrainPreviewPayload payload) {
        if (!hasServerAtlasWorldHash || serverAtlasWorldHash != payload.worldHash()) return;
        try {
            RingTerrainPreviewStage stage = payload.stage();
            RingTerrainPreview decoded = RingTerrainPreview.decode(payload.data());
            if (decoded.worldHash() != payload.worldHash()) {
                RingWorldMod.LOGGER.warn("Rejected RingWorld terrain preview with mismatched world identity");
                return;
            }
            terrainPreview = decoded;
            terrainPreviewStage = stage.ordinal();
            terrainAtlasRevision++;
            RingWorldMod.LOGGER.info("RingWorld {} terrain preview ready: {}x{} ({} compressed bytes)",
                    stage.logLabel(), decoded.columns(), decoded.rows(), payload.data().length);
        } catch (IOException | RuntimeException exception) {
            RingWorldMod.LOGGER.warn("Rejected invalid RingWorld terrain preview", exception);
        }
    }
    static boolean downloadingAtlas() { return CACHE_POLICY.waitingForCommit(); }
    public static int terrainAtlasRevision() { return terrainAtlasRevision; }
    public static long terrainAtlasDurableRevision() {
        RingTerrainAtlas atlas = terrainAtlas;
        return atlas == null ? 0L : atlas.revision();
    }

    public static long serverAtlasWorldHash() {
        return serverAtlasWorldHash;
    }
    public static boolean hasServerAtlasWorldHash() {
        return hasServerAtlasWorldHash;
    }

    /** Publish the completed image immediately. Cache the ordered revision separately. */
    public static void saveTerrainAtlasIfDue(boolean force) {
        publishTerrainAtlasIfDue(force);
        saveTerrainAtlasCacheIfDue(force);
    }

    private static void saveTerrainAtlasCacheIfDue(boolean force) {
        if (terrainAtlasSave != null && terrainAtlasSave.isCompletedExceptionally()) {
            CACHE_POLICY.markDirty();
            terrainAtlasSave = null;
        }
        RingTerrainAtlas atlas = terrainAtlas;
        Path cache = terrainAtlasCachePath;
        if (atlas == null || cache == null) return;
        long now = System.currentTimeMillis();
        if (!CACHE_POLICY.due(force, atlas.isComplete(), now, lastTerrainAtlasChangeMillis)) return;
        long snapshotStarted = System.nanoTime();
        terrainAtlasSave = CACHE_WRITER.submit(cache, atlas);
        long snapshotNanos = System.nanoTime() - snapshotStarted;
        if (snapshotNanos >= 16000000L)
            RingWorldMod.LOGGER.warn("RingWorld render stall candidate: cache snapshot/submission took {} ms", snapshotNanos / 1000000.0);
        terrainAtlasSave.whenComplete((ignored, exception) -> {
            if (exception != null)
                RingWorldMod.LOGGER.error("Could not save client RingWorld terrain atlas " + cache, exception);
        });
        CACHE_POLICY.submitted(now);
    }

    /**
     * Avoids rebuilding the complete-ring texture once per incoming network tile.
     */
    private static void publishTerrainAtlasIfDue(boolean force) {
        if (!terrainAtlasPendingRender) return;
        long now = System.currentTimeMillis();
        if (!force) {
            RingTerrainAtlas atlas = terrainAtlas;
            if (atlas != null && atlas.isComplete()) {
                // Distant LOD may trail authoritative block state briefly.
                // Batch natural leaf/fluid/terrain settling into one upload
                // after three quiet seconds, while bounding continuous churn
                // to a ten-second maximum delay.
                boolean quiet = now - lastTerrainAtlasChangeMillis >= 3000L;
                boolean maximumDelayReached = now - terrainAtlasPendingSinceMillis >= 10000L;
                if (!quiet && !maximumDelayReached) return;
            } else if (now - lastTerrainAtlasPublishMillis < 1000L) {
                return;
            }
        }
        terrainAtlasRevision++;
        terrainAtlasPendingRender = false;
        lastTerrainAtlasPublishMillis = now;
        terrainAtlasPendingSinceMillis = 0L;
    }

    public static void clear() {
        saveTerrainAtlasIfDue(true);
        layoutFingerprint = 0L;
        generatorSeed = 0L;
        terrainAtlas = null;
        pendingRepair = null;
        pendingAtlasInstall = null;
        terrainPreview = null;
        terrainPreviewStage = -1;
        serverAtlasWorldHash = 0L;
        hasServerAtlasWorldHash = false;
        terrainAtlasCachePath = null;
        // Queued immutable snapshots retain their own paths and finish in order.
        // Their completions must never mark a later session dirty.
        terrainAtlasSave = null;
        CACHE_POLICY.reset(false);
        terrainAtlasPendingRender = false;
        lastTerrainAtlasPublishMillis = 0L;
        terrainAtlasPendingSinceMillis = 0L;
        lastTerrainAtlasChangeMillis = 0L;
        terrainAtlasRevision++;
    }
}
