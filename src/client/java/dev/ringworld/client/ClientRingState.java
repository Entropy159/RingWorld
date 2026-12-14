package dev.ringworld.client;

import dev.entropy159.lib.client.config.ClientConfig;
import dev.ringworld.RingWorldMod;
import dev.ringworld.api.RingAxis;
import dev.ringworld.api.RingWorldApi;
import dev.ringworld.config.RingWorldConfig;
import dev.ringworld.net.RingTerrainAtlasMetadataPayload;
import dev.ringworld.net.RingTerrainPreviewPayload;
import dev.ringworld.world.RingGeometry;
import dev.ringworld.world.RingTerrainPreview;
import dev.ringworld.world.RingTerrainPreviewStage;
import dev.ringworld.world.atlas.RingAtlasCacheWriter;
import dev.ringworld.world.atlas.RingTerrainAtlas;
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
    private static volatile RingTerrainPreview terrainPreview;
    private static volatile int terrainPreviewStage = -1;
    private static volatile long serverAtlasWorldHash;
    private static volatile boolean hasServerAtlasWorldHash;
    @Nullable
    private static Path terrainAtlasCachePath;
    private static int terrainAtlasRevision;
    private static boolean terrainAtlasDirty;
    private static boolean terrainAtlasPendingRender;
    private static long lastTerrainAtlasSaveMillis;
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
        pendingAtlasInstall = null;
        terrainPreview = null;
        terrainPreviewStage = -1;
        serverAtlasWorldHash = 0L;
        hasServerAtlasWorldHash = false;
        terrainAtlasCachePath = null;
        terrainAtlasRevision++;
        terrainAtlasDirty = false;
        terrainAtlasPendingRender = false;
        terrainAtlasPendingSinceMillis = 0L;
        lastTerrainAtlasChangeMillis = 0L;
        lastTerrainAtlasSaveMillis = 0L;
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
    public static void installTerrainAtlas(RingTerrainAtlasMetadataPayload metadata, Consumer<Boolean> requestTiles) {
        RingGeometry current = geometry();
        if (current == null || metadata.tileSize() != RingTerrainAtlas.TILE_SIZE || metadata.revision() < 0L) return;
        var empty = new RingTerrainAtlas(current, metadata.dimension(), metadata.worldHash(), metadata.sampleStep());
        if (empty.columns() != metadata.columns() || empty.rows() != metadata.rows()) {
            RingWorldMod.LOGGER.warn("Server RingWorld terrain atlas dimensions do not match ring geometry");
            return;
        }
        ResourceKey<Level> newDimension = metadata.dimension();
        Path cache = cacheDirectory.resolve("terrain-" + newDimension.identifier().toLanguageKey() + "-" + Long.toUnsignedString(metadata.worldHash(), 16) + ".rwat.gz");
        terrainAtlas = null;
        pendingAtlasInstall = empty;
        serverAtlasWorldHash = metadata.worldHash();
        hasServerAtlasWorldHash = true;
        terrainAtlasCachePath = cache;
        terrainAtlasSave = null;
        terrainAtlasRevision++;
        terrainAtlasDirty = false;
        terrainAtlasPendingRender = false;
        CACHE_READER.execute(() -> {
            if (pendingAtlasInstall != empty) return;
            RingTerrainAtlas cached = empty;
            try {
                if (Files.exists(cache)) {
                    cached = RingTerrainAtlas.loadMatchingCache(cache, current, dimension, metadata.worldHash(), metadata.revision(), metadata.sampleStep(), metadata.contentFingerprint()).orElse(empty);
                    if (cached == empty && metadata.complete()) {
                        // Only against a COMPLETE server atlas: the stream then re-sends every
                        // tile. Against a partial one (a world reset with the same seed and
                        // settings) old cells the server has not sampled yet would stay, and the
                        // client would treat its old copy as the finished surface.
                        // A busy server bumps the atlas revision on every surface edit, so an
                        // exact match is rare and a full re-stream can take minutes. Show the
                        // stale cache now; the full stream still overwrites every tile. Revision
                        // 0 keeps the request a cache miss and lets the server's commit land.
                        RingTerrainAtlas stale = RingTerrainAtlas.load(cache, current, metadata.worldHash());
                        if (stale.sampleStep() == metadata.sampleStep()) {
                            stale.markStaleCache();
                            cached = stale;
                        }
                    }
                }
            } catch (IOException exception) {
                RingWorldMod.LOGGER.warn("Ignoring invalid client RingWorld terrain cache {}", cache, exception);
            }
            RingTerrainAtlas result = cached;
            Minecraft.getInstance().execute(() -> {
                if (pendingAtlasInstall != empty) return;
                pendingAtlasInstall = null;
                terrainAtlas = result;
                terrainAtlasRevision++;
                RingWorldMod.LOGGER.info("RingWorld terrain atlas ready: {}/{} cached cells ({}%)", result.presentCount(), result.cellCount(), Math.round(result.completion() * 1000.0) / 10.0);
                requestTiles.accept(result.isComplete() && result.revision() == metadata.revision());
            });
        });
    }

    public static void applyTerrainAtlasTile(long worldHash, int tileX, int tileZ, byte[] data) {
        RingTerrainAtlas atlas = terrainAtlas;
        if (atlas == null || atlas.worldHash() != worldHash) return;
        try {
            boolean wasComplete = atlas.isComplete();
            if (!atlas.applyTile(tileX, tileZ, data)) return;
            boolean becameComplete = !wasComplete && atlas.isComplete();
            terrainAtlasDirty = true;
            long now = System.currentTimeMillis();
            if (!terrainAtlasPendingRender) terrainAtlasPendingSinceMillis = now;
            terrainAtlasPendingRender = true;
            lastTerrainAtlasChangeMillis = now;
            // Force the first complete surface immediately. Later updates to
            // an already-complete atlas use the normal coalescing windows so
            // a dirty-tile burst cannot rebuild the full texture and mesh for
            // every packet.
            publishTerrainAtlasIfDue(becameComplete);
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
            if (!atlas.commitRevision(revision)) return;
            terrainAtlasDirty = true;
            // Changed tiles already request a visual publication. A revision
            // commit is a durable transaction marker, not a texture change;
            // forcing another render generation here rebuilt an identical
            // complete-ring texture after every tile batch.
            saveTerrainAtlasCacheIfDue(false);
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
            RingWorldMod.LOGGER.info("RingWorld {} seed preview ready: {}x{} ({} compressed bytes)", stage.logLabel(), decoded.columns(), decoded.rows(), payload.data().length);
        } catch (IOException | RuntimeException exception) {
            RingWorldMod.LOGGER.warn("Rejected invalid RingWorld terrain preview", exception);
        }
    }

    public static int terrainAtlasRevision() {
        return terrainAtlasRevision;
    }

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

    /**
     * Coalesces partial-cache writes while saving a newly completed atlas immediately.
     */
    public static void saveTerrainAtlasIfDue(boolean force) {
        publishTerrainAtlasIfDue(force);
        saveTerrainAtlasCacheIfDue(force);
    }

    private static void saveTerrainAtlasCacheIfDue(boolean force) {
        if (terrainAtlasSave != null && terrainAtlasSave.isCompletedExceptionally()) {
            terrainAtlasDirty = true;
            terrainAtlasSave = null;
        }
        RingTerrainAtlas atlas = terrainAtlas;
        Path cache = terrainAtlasCachePath;
        if (!terrainAtlasDirty || atlas == null || cache == null) return;
        long now = System.currentTimeMillis();
        if (!force && now - lastTerrainAtlasSaveMillis < 10000L) return;
        // A complete Atlas is already available from the server. Wait until
        // active tile changes settle before copying the whole client cache;
        // the forced disconnect save still captures the latest state.
        if (!force && atlas.isComplete() && now - lastTerrainAtlasChangeMillis < 10000L) return;
        long snapshotStarted = System.nanoTime();
        terrainAtlasSave = CACHE_WRITER.submit(cache, atlas);
        long snapshotNanos = System.nanoTime() - snapshotStarted;
        if (snapshotNanos >= 16000000L)
            RingWorldMod.LOGGER.warn("RingWorld render stall candidate: cache snapshot/submission took {} ms", snapshotNanos / 1000000.0);
        terrainAtlasSave.whenComplete((ignored, exception) -> {
            if (exception != null)
                RingWorldMod.LOGGER.error("Could not save client RingWorld terrain atlas " + cache, exception);
        });
        terrainAtlasDirty = false;
        lastTerrainAtlasSaveMillis = now;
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
        pendingAtlasInstall = null;
        terrainPreview = null;
        terrainPreviewStage = -1;
        serverAtlasWorldHash = 0L;
        hasServerAtlasWorldHash = false;
        terrainAtlasCachePath = null;
        // Queued immutable snapshots retain their own paths and finish in order.
        // Their completions must never mark a later session dirty.
        terrainAtlasSave = null;
        terrainAtlasDirty = false;
        terrainAtlasPendingRender = false;
        lastTerrainAtlasSaveMillis = 0L;
        lastTerrainAtlasPublishMillis = 0L;
        terrainAtlasPendingSinceMillis = 0L;
        lastTerrainAtlasChangeMillis = 0L;
        terrainAtlasRevision++;
    }
}
