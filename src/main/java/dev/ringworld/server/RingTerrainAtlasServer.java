package dev.ringworld.server;

import dev.ringworld.RingWorldMod;
import dev.ringworld.net.*;
import dev.ringworld.world.*;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permission;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.level.chunk.LevelChunk;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Loader-neutral command and streaming coordinator for the authoritative atlas service.
 */
public final class RingTerrainAtlasServer {
    private static final int STREAM_TILES_PER_TICK = 8;
    private static final int PROGRESS_INTERVAL_TICKS = 20;
    private static final Map<UUID, ClientStream> STREAMS = new HashMap<>();
    private static final Map<ServerLevel, RingAtlasTileHistory> TILE_HISTORY = new WeakHashMap<>();
    private static final Map<UUID, ProgressObserver> PROGRESS_OBSERVERS = new HashMap<>();
    private static final Map<ServerLevel, PreviewJob> PREVIEW_JOBS = new WeakHashMap<>();
    private static final ExecutorService PREVIEW_EXECUTOR = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "RingWorld staged terrain preview");
        thread.setDaemon(true);
        return thread;
    });

    private static String dayCycleLocal(ServerLevel world, RingGeometry geometry, long worldTicks, double x) {
        long local = Math.floorMod(dev.ringworld.world.RingOrbitalDay.localTicks(geometry, worldTicks, x), 24000L);
        long minutes = Math.floorMod((local + 6000L) * 60L / 1000L, 24L * 60L);
        float skyLight = world.environmentAttributes().getValue(net.minecraft.world.attribute.EnvironmentAttributes.SKY_LIGHT_LEVEL, new net.minecraft.world.phys.Vec3(x, world.getSeaLevel(), 0.0));
        return String.format("%02d:%02d (sky light %.1f)", minutes / 60, minutes % 60, skyLight);
    }

    public static void load(ServerLevel world) {
        RingAtlasPregenerationService.load(world);
    }

    public static void unload(ServerLevel world) {
        RingAtlasPregenerationService.unload(world);
        TILE_HISTORY.remove(world);
        STREAMS.entrySet().removeIf(entry -> entry.getValue().world == world);
        PROGRESS_OBSERVERS.entrySet().removeIf(entry -> entry.getValue().world == world);
        PreviewJob previewJob = PREVIEW_JOBS.remove(world);
        if (previewJob != null) previewJob.cancel();
    }

    public static void captureLoadedChunk(ServerLevel world, LevelChunk chunk) {
        RingAtlasPregenerationService.captureLoadedChunk(world, chunk);
    }

    public static void tick(ServerLevel world) {
        RingAtlasPregenerationService.tick(world);
        if (world.getGameTime() % RingAtlasPregenerationService.TILE_PUBLICATION_INTERVAL_TICKS == 0) {
            queueDirtyTiles(world, RingAtlasPregenerationService.drainDirtyTiles(world));
        }
        streamTiles(world);
        publishObservedStatus(world);
    }

    /**
     * Sent after geometry acknowledgement, before the client asks for missing tiles.
     */
    public static void sendMetadata(ServerPlayer player) {
        ServerLevel level = player.level();
        if (!ServerPlayNetworking.canSend(player, RingTerrainAtlasMetadataPayload.TYPE) || !ServerPlayNetworking.canSend(player, RingTerrainAtlasTilePayload.TYPE) || !ServerPlayNetworking.canSend(player, RingTerrainAtlasRevisionPayload.TYPE) || !ServerPlayNetworking.canSend(player, RingTerrainPreviewPayload.TYPE)) {
            player.connection.disconnect(Component.literal("RingWorld client terrain-atlas protocol is missing or out of date."));
            return;
        }
        RingTerrainAtlas atlas;
        try {
            atlas = RingAtlasPregenerationService.atlas(level);
        } catch (IllegalStateException e) {
            RingWorldMod.LOGGER.error("Error getting atlas to send metadata to player! ", e);
            return;
        }
        ServerPlayNetworking.send(player, new RingTerrainAtlasMetadataPayload(atlas.dimension(), atlas.worldHash(), atlas.sampleStep(), atlas.columns(), atlas.rows(), RingTerrainAtlas.TILE_SIZE, atlas.presentCount(), atlas.isComplete(), atlas.revision(), atlas.contentFingerprint()));
        sendPreview(player, level, atlas);
        // Geometry acknowledgement is the first point at which a client can
        // safely bind this status to a RingWorld layout.
        PROGRESS_OBSERVERS.put(player.getUUID(), new ProgressObserver(level));
        sendPregenerationStatus(player, level, Optional.empty());
    }

    private static void sendPreview(ServerPlayer player, ServerLevel world, RingTerrainAtlas atlas) {
        PreviewJob job = PREVIEW_JOBS.get(world);
        if (job != null && (job.cancelled || job.overview || job.worldHash != atlas.worldHash())) {
            job.cancel();
            PREVIEW_JOBS.remove(world);
            job = null;
        }
        if (job == null) {
            job = new PreviewJob(atlas.worldHash());
            PREVIEW_JOBS.put(world, job);
            startPreviewJob(world, atlas, job);
        }
        if (job.latestData != null) {
            sendPreviewPayload(player, atlas.worldHash(), job.latestData, job.latestStage);
        }
    }

    /**
     * One bounded, disposable overview per world for cold subscribers.
     */
    private static void prepareOverview(ServerLevel world, RingTerrainAtlas atlas) {
        PreviewJob previous = PREVIEW_JOBS.get(world);
        if (previous != null) {
            if (previous.reusableOverview(atlas)) return;
            previous.cancel();
        }
        PreviewJob job = new PreviewJob(atlas.worldHash(), true, atlas.contentFingerprint());
        PREVIEW_JOBS.put(world, job);
        RingTerrainAtlas snapshot = atlas.snapshot();
        var server = world.getServer();
        job.start(PREVIEW_EXECUTOR, () -> {
            try {
                if (job.cancelled) return;
                byte[] encoded = RingTerrainPreview.fromAtlas(snapshot).encode();
                if (job.cancelled) return;
                server.execute(() -> {
                    if (job.cancelled || PREVIEW_JOBS.get(world) != job) return;
                    job.latestData = encoded;
                    job.latestStage = RingTerrainPreviewStage.CURRENT;
                });
            } catch (IOException | RuntimeException exception) {
                job.cancelled = true;
                RingWorldMod.LOGGER.warn("Could not prepare RingWorld Atlas overview. Tile transfer continues", exception);
            }
        });
    }

    private static void startPreviewJob(ServerLevel world, RingTerrainAtlas atlas, PreviewJob job) {
        var server = world.getServer();
        var generator = RingTerrainPreviewGenerator.capture(world, atlas.worldHash(), atlas.geometry());
        job.start(PREVIEW_EXECUTOR, () -> {
            try {
                for (RingTerrainPreviewStage stage : RingTerrainPreviewStage.values()) {
                    if (job.cancelled) return;
                    RingWorldMod.LOGGER.debug("Starting RingWorld {} seed preview for {}",
                            stage.logLabel(), job.worldHash);
                    RingTerrainPreview preview = generator.generate(stage);
                    if (preview == null || job.cancelled) return;
                    byte[] encoded = preview.encode();
                    if (job.cancelled) return;
                    server.execute(() -> publishPreview(world, job, stage, encoded));
                }
            } catch (CancellationException ignored) {
                RingWorldMod.LOGGER.info("Cancelled staged RingWorld seed preview for {}", job.worldHash);
            } catch (IOException | RuntimeException exception) {
                RingWorldMod.LOGGER.warn("Could not build staged RingWorld terrain preview; retaining the last available stage", exception);
            }
        });
    }

    private static void publishPreview(ServerLevel world, PreviewJob job, RingTerrainPreviewStage stage,
                                       byte[] encoded) {
        if (job.cancelled || PREVIEW_JOBS.get(world) != job) return;
        RingTerrainAtlas current;
        try {
            current = RingAtlasPregenerationService.atlas(world);
        } catch (IllegalStateException ignored) {
            job.cancel();
            return;
        }
        if (current.worldHash() != job.worldHash || current.isComplete()) {
            job.cancel();
            return;
        }
        job.latestData = encoded;
        job.latestStage = stage;
        for (ServerPlayer player : world.players()) {
            if (ServerPlayNetworking.canSend(player, RingTerrainPreviewPayload.TYPE)) {
                sendPreviewPayload(player, current.worldHash(), encoded, stage);
            }
        }
    }

    private static void sendPreviewPayload(ServerPlayer player, long worldHash, byte[] encoded, RingTerrainPreviewStage stage) {
        if (stage == null) return;
        ServerPlayNetworking.send(player, new RingTerrainPreviewPayload(worldHash, stage, encoded));
        RingWorldMod.LOGGER.info("Sent RingWorld {} seed preview to {} ({} KiB compressed)", stage.logLabel(), player.getName().getString(), Math.max(1, encoded.length / 1024));
    }

    public static void requestTiles(ServerPlayer player, long worldHash, long clientRevision, boolean cacheComplete, long cacheFingerprint) {
        ServerLevel overworld = player.level();
        RingTerrainAtlas atlas;
        try {
            atlas = RingAtlasPregenerationService.atlas(overworld);
        } catch (IllegalStateException ignored) {
            return;
        }
        if (atlas.worldHash() != worldHash || clientRevision < 0L) return;
        boolean exactCompleteCache = cacheComplete && atlas.isComplete() && clientRevision == atlas.revision()
                && cacheFingerprint == atlas.contentFingerprint();
        var history = TILE_HISTORY.get(overworld);
        Set<RingAtlasPregenerationService.TileCoordinate> repair = !exactCompleteCache && cacheComplete
                && history != null && !RingAtlasPregenerationService.hasPendingDirtyTiles(overworld)
                ? history.since(atlas, clientRevision, cacheFingerprint) : Set.of();
        boolean cold = !exactCompleteCache && repair.isEmpty();
        var order = cold && atlas.isComplete() && player.level() == overworld
                ? RingAtlasTileOrder.around(atlas, player.getX(), player.getZ()) : null;
        ClientStream stream = new ClientStream(overworld, atlas,
                cold ? -1L : clientRevision, order);
        STREAMS.put(player.getUUID(), stream);
        if (!repair.isEmpty()) {
            // Use the ordinary live queue and its eight-tile budget, including
            // any further changes that arrive while the player catches up.
            for (var tile : repair) stream.queueChange(tile);
            RingWorldMod.LOGGER.info("Repairing RingWorld terrain atlas for {} from revision {} with {} tiles",
                    player.getName().getString(), clientRevision, repair.size());
        } else if (cold) {
            if (stream.awaitingOverview() && !Boolean.getBoolean("ringworld.disableSeedPreview")
                    && ServerPlayNetworking.canSend(player, RingTerrainPreviewPayload.TYPE)) {
                prepareOverview(overworld, atlas);
            } else {
                stream.awaitingOverview = false;
            }
            RingWorldMod.LOGGER.info("Streaming {} populated RingWorld terrain atlas tiles to {}",
                    stream.initialTiles.cardinality(), player.getName().getString());
        }
    }

    /**
     * Fabric lifecycle adapter calls this on disconnect so old observer state cannot leak into a new session.
     */
    public static void clearPlayer(ServerPlayer player) {
        STREAMS.remove(player.getUUID());
        PROGRESS_OBSERVERS.remove(player.getUUID());
    }

    public static String status(ServerLevel world) {
        return RingAtlasPregenerationService.status(world);
    }

    private static boolean canControl(ServerPlayer player) {
        boolean integratedOwner = player.level().getServer().isSingleplayer() && player.level().getServer().isSingleplayerOwner(new NameAndId(player.getGameProfile()));
        boolean gamemaster = player.permissions().hasPermission(new Permission.HasCommandLevel(PermissionLevel.GAMEMASTERS));
        return integratedOwner || gamemaster;
    }

    private static void publishObservedStatus(ServerLevel world) {
        long tick = world.getGameTime();
        for (ServerPlayer player : world.players()) {
            ProgressObserver observer = PROGRESS_OBSERVERS.get(player.getUUID());
            if (observer == null || observer.world != world) continue;
            AtlasPregenerationState current = currentState(world);
            if (observer.state != current || tick - observer.lastSentTick >= PROGRESS_INTERVAL_TICKS) {
                sendPregenerationStatus(player, world, Optional.empty());
            }
        }
    }

    private static AtlasPregenerationState currentState(ServerLevel world) {
        return RingAtlasPregenerationService.active(world).map(handle -> handle.progress().state()).orElse(AtlasPregenerationState.IDLE);
    }

    private static void sendPregenerationStatus(ServerPlayer player, ServerLevel world, Optional<String> message) {
        if (!ServerPlayNetworking.canSend(player, RingAtlasPregenerationStatusPayload.TYPE)) return;
        RingTerrainAtlas atlas;
        try {
            atlas = RingAtlasPregenerationService.atlas(world);
        } catch (IllegalStateException ignored) {
            return;
        }
        long chunks = RingAtlasPregenerationCursor.checkedTotalChunks(atlas.geometry().circumferenceChunks(), atlas.geometry().widthChunks());
        AtlasPregenerationProgress progress = RingAtlasPregenerationService.active(world).map(AtlasPregenerationHandle::progress).orElseGet(() -> AtlasPregenerationProgress.snapshot(AtlasPregenerationState.IDLE, 0, chunks, atlas.presentCount(), atlas.presentCount(), atlas.cellCount(), java.time.Duration.ZERO, Optional.empty()));
        AtlasPregenerationStatus status = new AtlasPregenerationStatus(atlas.worldHash(), atlas.geometry().circumferenceBlocks(), atlas.geometry().widthBlocks(), RingTerrainAtlas.FORMAT_VERSION, atlas.sampleStep(), chunks, atlas.presentChunkCount(), progress, canControl(player), message);
        ServerPlayNetworking.send(player, new RingAtlasPregenerationStatusPayload(status));
        ProgressObserver observer = PROGRESS_OBSERVERS.get(player.getUUID());
        if (observer != null && observer.world == world) {
            observer.lastSentTick = world.getGameTime();
            observer.state = progress.state();
        }
    }

    private static void queueDirtyTiles(ServerLevel world, Set<RingAtlasPregenerationService.TileCoordinate> dirty) {
        TILE_HISTORY.computeIfAbsent(world, ignored -> new RingAtlasTileHistory())
                .published(RingAtlasPregenerationService.atlas(world), dirty);
        if (dirty.isEmpty()) return;
        for (ClientStream stream : STREAMS.values()) {
            if (stream.world != world) continue;
            for (RingAtlasPregenerationService.TileCoordinate tile : dirty) stream.queueChange(tile);
        }
    }

    private static void streamTiles(ServerLevel world) {
        RingTerrainAtlas atlas;
        try {
            atlas = RingAtlasPregenerationService.atlas(world);
        } catch (IllegalStateException ignored) {
            return;
        }
        // A stage can take tens of seconds. Stop its own future as soon
        // as the live Atlas is complete, even without players or a callback.
        PreviewJob preview = PREVIEW_JOBS.get(world);
        if (preview != null && preview.retireIfObsolete(atlas.worldHash(), atlas.isComplete())) {
            PREVIEW_JOBS.remove(world, preview);
        }
        TileBatch batch = null;
        for (ServerPlayer player : world.players()) {
            ClientStream stream = STREAMS.get(player.getUUID());
            if (stream == null || stream.world != world || !ServerPlayNetworking.canSend(player, RingTerrainAtlasTilePayload.TYPE))
                continue;
            if (stream.awaitingOverview()) {
                PreviewJob job = PREVIEW_JOBS.get(world);
                if (job == null || job.cancelled || !job.overview || job.worldHash != atlas.worldHash()
                        || !atlas.isComplete() || stream.nextInitialTile < 0) {
                    stream.awaitingOverview = false;
                } else if (job.latestData != null) {
                    stream.awaitingOverview = false;
                    if (ServerPlayNetworking.canSend(player, RingTerrainPreviewPayload.TYPE)) {
                        sendPreviewPayload(player, atlas.worldHash(), job.latestData, job.latestStage);
                    }
                }
            }
            for (int count = 0; count < STREAM_TILES_PER_TICK && stream.hasTiles(); count++) {
                RingAtlasPregenerationService.TileCoordinate tile = stream.nextTile();
                if (batch == null && world.players().size() > 1) batch = new TileBatch(atlas);
                byte[] data = batch == null ? atlas.encodeTile(tile.x(), tile.z()) : batch.data(tile);
                ServerPlayNetworking.send(player, new RingTerrainAtlasTilePayload(atlas.worldHash(), tile.x(), tile.z(), data));
            }
            if (!stream.hasTiles() && atlas.isComplete() && !RingAtlasPregenerationService.hasPendingDirtyTiles(world)) {
                if (stream.committedRevision != atlas.revision() && ServerPlayNetworking.canSend(player, RingTerrainAtlasRevisionPayload.TYPE)) {
                    ServerPlayNetworking.send(player, new RingTerrainAtlasRevisionPayload(atlas.worldHash(), atlas.revision()));
                    stream.committedRevision = atlas.revision();
                }
            }
        }
    }

    /**
     * One world, one server tick. The two loader transports read these bytes
     * without mutating them. Keep at most two players' tile budgets even if
     * everyone is streaming a different area.
     */
    static final class TileBatch {
        private final RingTerrainAtlas atlas;
        private final Map<RingAtlasPregenerationService.TileCoordinate, byte[]> encoded = new HashMap<>();
        private long fingerprint;

        TileBatch(RingTerrainAtlas atlas) {
            this.atlas = atlas;
            this.fingerprint = atlas.contentFingerprint();
        }

        byte[] data(RingAtlasPregenerationService.TileCoordinate tile) {
            // A reentrant send hook can edit the world before a revision advances.
            if (fingerprint != atlas.contentFingerprint()) {
                encoded.clear();
                fingerprint = atlas.contentFingerprint();
            }
            byte[] data = encoded.get(tile);
            if (data != null) return data;
            data = atlas.encodeTile(tile.x(), tile.z());
            if (encoded.size() < 2 * STREAM_TILES_PER_TICK) encoded.put(tile, data);
            return data;
        }
    }

    static final class ClientStream {
        private final ServerLevel world;
        private final int columns;
        private final java.util.BitSet initialTiles;
        private final RingAtlasTileOrder order;
        private int initialOrdinal;
        private int nextInitialTile;
        private boolean lastWasChange;
        private boolean awaitingOverview;
        private final LinkedHashSet<RingAtlasPregenerationService.TileCoordinate> changes = new LinkedHashSet<>();
        private long committedRevision;

        ClientStream(ServerLevel world, RingTerrainAtlas atlas, long committedRevision) {
            this(world, atlas, committedRevision, null);
        }

        ClientStream(ServerLevel world, RingTerrainAtlas atlas, long committedRevision, RingAtlasTileOrder order) {
            this.world = world;
            this.columns = atlas.tileColumns();
            this.initialTiles = committedRevision >= 0 ? new java.util.BitSet() : atlas.populatedTiles();
            // No preview traffic for warm subscriptions or sub-two-second downloads.
            this.awaitingOverview = committedRevision < 0 && atlas.isComplete()
                    && initialTiles.cardinality() >= STREAM_TILES_PER_TICK * 40;
            this.order = committedRevision < 0 && atlas.isComplete() ? order : null;
            nextInitialTile = this.order == null ? initialTiles.nextSetBit(0) : this.order.index(0);
            this.committedRevision = committedRevision;
        }

        boolean awaitingOverview() {
            return awaitingOverview;
        }

        void queueChange(RingAtlasPregenerationService.TileCoordinate tile) {
            // Pending initial tiles will be read live. Newly populated or already-sent tiles need delivery.
            if (!initialTiles.get(tile.z() * columns + tile.x())) changes.add(tile);
        }

        public boolean hasTiles() {
            return nextInitialTile >= 0 || !changes.isEmpty();
        }

        public RingAtlasPregenerationService.TileCoordinate nextTile() {
            if (!changes.isEmpty() && (nextInitialTile < 0 || !lastWasChange)) {
                lastWasChange = true;
                return changes.removeFirst();
            }
            lastWasChange = false;
            int index = nextInitialTile;
            initialTiles.clear(index);
            nextInitialTile = order == null ? initialTiles.nextSetBit(index + 1) : order.index(++initialOrdinal);
            return new RingAtlasPregenerationService.TileCoordinate(index % columns, index / columns);
        }
    }

    private static final class ProgressObserver {
        private final ServerLevel world;
        private long lastSentTick = Long.MIN_VALUE / 2;
        private AtlasPregenerationState state;

        private ProgressObserver(ServerLevel world) {
            this.world = world;
        }
    }

    public static final class PreviewJob {
        private final long worldHash;
        private final boolean overview;
        private final long fingerprint;
        private volatile boolean cancelled;
        private Future<?> future;
        private byte[] latestData;
        private RingTerrainPreviewStage latestStage;

        PreviewJob(long worldHash) {
            this(worldHash, false, 0L);
        }

        PreviewJob(long worldHash, boolean overview, long fingerprint) {
            this.worldHash = worldHash;
            this.overview = overview;
            this.fingerprint = fingerprint;
        }

        /**
         * Seed stages belong to incomplete worlds. A cold download's
         * overview instead belongs to a complete Atlas.
         */
        boolean retireIfObsolete(long currentHash, boolean complete) {
            if (!cancelled && currentHash == worldHash && complete == overview) return false;
            cancel();
            return true;
        }

        boolean reusableOverview(RingTerrainAtlas atlas) {
            // Let concurrent joins share a running snapshot even during edits.
            // Live tiles always supersede it. Revalidate a completed job on reuse.
            return overview && !cancelled && worldHash == atlas.worldHash()
                    && (latestData == null || fingerprint == atlas.contentFingerprint());
        }

        // start/cancel are server-thread-owned. ExecutorService.submit supplies
        // a FutureTask whose cancellation interrupts only its own running task.
        public void start(ExecutorService executor, Runnable action) {
            future = executor.submit(action);
        }

        public void cancel() {
            cancelled = true;
            if (future != null) future.cancel(true);
        }
    }
}
