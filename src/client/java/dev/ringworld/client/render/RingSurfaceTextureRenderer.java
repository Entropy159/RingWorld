package dev.ringworld.client.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.ringworld.RingWorldMod;
import dev.ringworld.client.ClientRingState;
import dev.ringworld.client.RingAtlasContrast;
import dev.ringworld.client.RingDistortionTuning;
import dev.ringworld.client.RingLocalClock;
import dev.ringworld.client.compat.DhAtlasSupport;
import dev.ringworld.client.config.RingWorldClientConfig;
import dev.ringworld.config.WallSettings;
import dev.ringworld.world.*;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import org.joml.*;

import java.lang.Math;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Static, texture-backed representation of the generated surface.
 *
 * <p>The mesh lives at the ring's real physical radius. Its texture U axis is
 * canonical circumference X and repeats exactly at X=0, while V is the finite
 * width. Player movement changes one model transform; it never rebuilds the
 * mesh or allocates distant vanilla chunk sections.</p>
 */
public final class RingSurfaceTextureRenderer {
    private static RingSurfaceBuffers vertexBuffer;
    private static int vertexCount;
    private static int[] layerOffsets;
    private static GpuTexture surfaceTexture;
    private static GpuTextureView surfaceTextureView;
    private static GpuTexture previousSurfaceTexture;
    private static GpuTextureView previousSurfaceTextureView;
    // Each texture carries the hashes of its own last upload. A morph can skip any number of revisions.
    private static RingSurfaceRowUpdates.Level[] surfaceHashes, previousHashes;
    private static float surfaceCompletion;
    private static float previousSurfaceCompletion;
    private static float surfaceFog;
    private static float previousSurfaceFog;
    private static long textureMorphStartedNanos;
    private static RingGeometry bufferedGeometry;
    private static long bufferedWorldHash;
    private static int bufferedAtlasRevision = -1;
    private static boolean bufferedMeshDetailed;
    private static long bufferedMeshHeightFingerprint = RingSurfaceBuildSnapshot.NO_DETAILED_HEIGHT_FINGERPRINT;
    private static long projectionDiagnosticWorldHash = Long.MIN_VALUE;
    private static int textureColumns;
    private static int textureRows;
    private static CompletableFuture<TextureBuild> pendingTextureBuild;
    private static StagedUpload stagedUpload;
    private static volatile long textureBuildGeneration;
    private static RingSurfaceStaging staging;
    // Serial even across clear/reload: abandoned jobs cannot multiply peak native allocations.
    private static final ExecutorService BUILD_WORKER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "RingWorld surface builder");
        thread.setDaemon(true);
        return thread;
    });

    private static final RingTeleportCoverage teleportCoverage = new RingTeleportCoverage();

    /**
     * Only a complete, currently displayed Atlas can supply live water colours.
     */
    public static GpuTextureView waterSurface() {
        var atlas = DhAtlasSupport.displayedSource();
        return atlas != null && atlas.worldHash() == bufferedWorldHash && surfaceCompletion == 1F ? surfaceTextureView : null;
    }

    public static float teleportCoverage(Minecraft client, RingGeometry geometry, Camera camera) {
        if (client.level == null || vertexBuffer == null || !geometry.equals(bufferedGeometry) || camera.getFluidInCamera() == FogType.WATER)
            return 0;
        return teleportCoverage.opacity(client, geometry, camera.position());
    }

    public static List<RenderPipeline> extraPipelines() {
        return List.of(RingCloudRing.pipeline());
    }

    /**
     * @param skyColor the sky colour behind the ring, for the night-side floor. It goes in
     *                 the transform (texture matrix column 0) rather than being read from
     *                 the Fog uniform, which showed a wrong (orange) colour in the frame the
     *                 ring first appears; see {@link RingCloudRing#render}.
     */
    public static boolean render(RenderTarget target, PoseStack matrices, RingSkyView view, float alpha, Vector3fc skyColor) {
        RingGeometry geometry = view.geometry();
        Vec3 camera = view.eye();
        ClientLevel world = view.world();
        RingTerrainAtlas atlas = DhAtlasSupport.select();
        // Never fall through to buffers left by another world while the
        // current world's atlas is absent or has no trustworthy cells. Session
        // callbacks normally destroy those resources; this guard makes the
        // world-hash boundary authoritative even if a callback is missed.
        if (atlas == null || world == null || !RingWorldClientConfig.get().enableAtlas()) return false;
        Minecraft client = Minecraft.getInstance();
        // Distant scenery must not remain visible through underwater fog.
        // Use the render camera (also correct for third person), retain buffers
        // for resurfacing, and leave real chunks to Minecraft's normal fog.
        if (staging != null) staging.expire(System.nanoTime());
        if (view.fluid() == FogType.WATER) return false;
        long resourceStarted = System.nanoTime();
        ensureResources(world, geometry, atlas);
        flagRenderStall("surface resource update (including allocation/release)", resourceStarted);
        if (!geometry.equals(bufferedGeometry) || atlas.worldHash() != bufferedWorldHash || vertexBuffer == null || surfaceTexture == null || vertexCount == 0)
            return false;

        float textureMorph = updateTextureMorph(System.nanoTime());
        float generationFog = RingSurfaceGenerationFog.transition(
                previousSurfaceFog, surfaceFog, textureMorph);
        double cameraAngle = Math.PI * 2.0 * geometry.wrapX(camera.x) / geometry.circumferenceBlocks();
        double cameraRadius = geometry.physicalRadiusAt(camera.y);
        if (projectionDiagnosticWorldHash != atlas.worldHash()) {
            projectionDiagnosticWorldHash = atlas.worldHash();
            double oppositeSurfaceDistance = geometry.oppositeReferenceSurfaceDistance(camera.y);
            double oppositeWidthEdgeDistance = geometry.maximumReferenceSurfaceDistance(camera.y, camera.z);
            float vanillaFarPlane = Math.max(client.options.getEffectiveRenderDistance() * 64.0F, client.options.cloudRange().get() * 16.0F);
            RingWorldMod.LOGGER.info("Ring proxy projection: level far plane={} blocks, radial-up opposite " + "surface={} blocks, far width edge={} blocks; " + "sky-depth compression required={}", String.format("%.2f", vanillaFarPlane), String.format("%.2f", oppositeSurfaceDistance), String.format("%.2f", oppositeWidthEdgeDistance), oppositeWidthEdgeDistance > vanillaFarPlane);
        }

        Matrix4fStack modelView = RenderSystem.getModelViewStack();
        modelView.pushMatrix();
        modelView.mul(matrices.last().pose());
        boolean deferred = RingSurfaceGpu.useDeferredAtlas(client, target);
        // Only the primary perspective pass has the standard negative-Z eye plane.
        var hidden = view.primary() && !deferred
                && RenderSystem.getProjectionType() == com.mojang.blaze3d.ProjectionType.PERSPECTIVE
                ? vertexBuffer.behindEye(modelView, geometry, camera, world.getMinY() + world.getHeight(),
                dev.ringworld.client.RingDistortionTuning.enabled()) : null;
        // Model vertices use global ring coordinates. Rotate the entire static
        // object into the camera's tangent frame, then move its centre to the
        // same local point used by curved real chunk vertices.
        if (!RingDistortionTuning.enabled()) {
            modelView.translate(0.0F, (float) cameraRadius, (float) -camera.z);
            modelView.rotateZ((float) -cameraAngle);
        }
        float bandWidth = RingLayerBand.bandWidth();
        GpuBufferSlice transforms = RenderSystem.getDynamicUniforms().writeTransform(modelView, new Vector4f(bandWidth, alpha, textureMorph, generationFog), new Vector3f((float) cameraAngle, (float) camera.z, RingSurfaceGpu.farBackgroundDepth()),
                // Translation stores the eye. The W components of columns 0 and 1 carry
                // the post-lighting flag and the active pack’s contrast strength.
                RingLocalClock.orbitalShaderParams(world, new Matrix4f().translation((float) camera.x, (float) camera.y, (float) camera.z)).m00(skyColor.x()).m01(skyColor.y()).m02(skyColor.z()).m03(deferred ? 1.0F : 0.0F).m13(deferred ? RingAtlasContrast.strength() : 0.0F));

        int first = 0, end = 0;
        if (layerOffsets != null) {
            int segments = layerOffsets.length - 1;
            double step = (double) geometry.circumferenceBlocks() / segments;
            int centre = (int) (geometry.wrapX(camera.x) / step);
            double range = dev.ringworld.world.RingLayerBand.drawRangeBlocks(
                    client.options.getEffectiveRenderDistance(), bandWidth);
            int radius = 1 + (int) Math.ceil(range / step);
            if (2L * radius + 1 < segments && geometry.physicalRadiusAt(world.getMaxY()) > 0) {
                first = Math.floorMod(centre - radius, segments);
                end = Math.floorMod(centre + radius + 1, segments);
            }
        }
        var alternateUniforms = view.primary() ? null : ((RingRenderUniforms.SkyViewSource) client.gameRenderer).ringworld$skyViewBuffer(world, view);
        RingSurfaceGpu.draw(client, target, vertexBuffer, hidden, vertexCount, layerOffsets, first, end, surfaceTextureView, textureMorph >= 1.0f || previousSurfaceTextureView == null ? surfaceTextureView : previousSurfaceTextureView, wallTextureView, transforms, alternateUniforms, deferred);
        modelView.popMatrix();
        return true;
    }

    private static GpuTexture wallTexture;
    private static GpuTextureView wallTextureView;
    private static RingWallTexture.ContentKey wallTextureKey;

    private static void ensureResources(ClientLevel world, RingGeometry geometry, RingTerrainAtlas atlas) {
        if (atlas == null) return;
        int revision = DhAtlasSupport.revision();
        boolean sameAtlas = geometry.equals(bufferedGeometry) && atlas.worldHash() == bufferedWorldHash;
        if (sameAtlas && revision == bufferedAtlasRevision && vertexBuffer != null && surfaceTexture != null && surfaceTextureView != null)
            return;

        RingSurfaceBuildSnapshot buildSnapshot = finishOrScheduleTextureBuild(world, geometry, atlas, revision);
        if (buildSnapshot == null) return;
        RingTerrainAtlas builtAtlas = buildSnapshot.atlas();
        boolean detailed = builtAtlas.isComplete();
        bufferedGeometry = geometry;
        bufferedWorldHash = builtAtlas.worldHash();
        bufferedAtlasRevision = buildSnapshot.renderRevision();
        RingWorldMod.LOGGER.info("Textured ring surface ready: {}x{} source atlas expanded to {}x{} GPU texture, " + "{} vertices, {} cells ({}%), mesh={}", builtAtlas.columns(), builtAtlas.rows(), textureColumns, textureRows, vertexCount, builtAtlas.presentCount(), Math.round(builtAtlas.completion() * 1000.0) / 10.0, detailed ? "terrain-height" : "progressive-reference-height");
    }

    /**
     * Returns the immutable atlas whose pixels were just uploaded, or null
     * while a build is pending. Callers must use the returned atlas for any
     * matching detailed mesh rather than sampling the live atlas again.
     */
    private static RingSurfaceBuildSnapshot finishOrScheduleTextureBuild(ClientLevel world, RingGeometry geometry, RingTerrainAtlas atlas, int revision) {
        if (pendingTextureBuild != null) {
            if (!pendingTextureBuild.isDone()) return null;
            try {
                stagedUpload = new StagedUpload(pendingTextureBuild.join());
            } catch (RuntimeException exception) {
                RingWorldMod.LOGGER.error("Could not build RingWorld surface texture", exception);
                return null;
            } finally {
                pendingTextureBuild = null;
            }
        }
        if (stagedUpload != null) {
            TextureBuild build = stagedUpload.build;
            int displayedRevision = geometry.equals(bufferedGeometry) && atlas.worldHash() == bufferedWorldHash ? bufferedAtlasRevision : -1;
            boolean retain = false;
            try {
                if (build.images().generation() == textureBuildGeneration && build.snapshot().canPublish(geometry, atlas.worldHash(), revision, displayedRevision)) {
                    if (stagedUpload.prepareNext()) {
                        retain = true;
                        return null;
                    }
                    stagedUpload.publish();
                    return build.snapshot();
                }
            } finally {
                if (!retain) {
                    stagedUpload.close();
                    stagedUpload = null;
                }
            }
        }

        var quality = RingWorldClientConfig.get().atlasQuality();
        long snapshotStarted = System.nanoTime();
        RingTerrainAtlas snapshot = atlas.snapshot();
        flagRenderStall("Atlas snapshot copy", snapshotStarted);
        RingRenderProfile profile = RingWorldClientConfig.get().renderProfile(geometry, 16.0);
        RingSurfaceBuildSnapshot buildSnapshot = new RingSurfaceBuildSnapshot(snapshot, revision);
        long generation = textureBuildGeneration;
        int worldBottomY = world.getMinY();
        var config = ClientRingState.config();
        assert config != null;
        MeshInputs meshInputs = new MeshInputs(RingGeometry.SURFACE_Y, worldBottomY + config.wallSettings().height(), RingWallShaderStyle.vertexColor(config.wallSettings(), ClientRingState.generatorSeed(), world), geometry.equals(bufferedGeometry) && atlas.worldHash() == bufferedWorldHash, vertexBuffer != null, bufferedMeshDetailed, bufferedMeshHeightFingerprint, config.wallSettings(), ClientRingState.generatorSeed(), worldBottomY, RingWallShaderStyle.paletteColors(config.wallSettings(), world), wallTextureView == null ? null : wallTextureKey, vertexBuffer == null ? null : vertexBuffer.layout);
        RingTerrainPreview preview = ClientRingState.terrainPreview();
        if (staging == null) staging = new RingSurfaceStaging();
        RingSurfaceStaging workspace = staging;
        pendingTextureBuild = CompletableFuture.supplyAsync(() -> buildTexture(buildSnapshot, generation, profile, quality, meshInputs, preview, workspace), BUILD_WORKER);
        return null;
    }

    /**
     * Runs entirely on the existing texture worker, including the complete-only hash scan.
     */
    private static TextureBuild buildTexture(RingSurfaceBuildSnapshot sourceSnapshot, long generation, RingRenderProfile profile, RingLodQuality quality, MeshInputs inputs, RingTerrainPreview preview, RingSurfaceStaging workspace) {
        if (generation != textureBuildGeneration) throw new CancellationException("obsolete surface job");
        long started = System.nanoTime();
        RingTerrainAtlas source = sourceSnapshot.atlas();
        // A partial atlas never needs the expanded final texture: its source
        // cells are the only trustworthy detail. Keeping the progressive
        // texture at source resolution bounds each coalesced rebuild; the
        // normal expanded texture is allocated once at completion.
        int targetColumns = source.isComplete()
                ? profile.textureColumns()
                : Math.min(Math.max(source.columns(), preview == null ? 0 : preview.columns()),
                profile.textureColumns());
        int targetRows = source.isComplete()
                ? profile.textureRows()
                : Math.min(Math.max(source.rows(), preview == null ? 0 : preview.rows()),
                profile.textureRows());
        var frame = workspace.work.prepareDisplay(source, quality, targetColumns, targetRows, preview);
        if (generation != textureBuildGeneration)
            throw new java.util.concurrent.CancellationException("obsolete surface job");
        RingSurfaceBuildSnapshot preparedSnapshot = workspace.work.prepareMeshSnapshot(frame, sourceSnapshot.renderRevision(),
                inputs.savedStyle().height() > 0 ? inputs.savedStyle().thickness() : 0);
        RingTerrainAtlas atlas = preparedSnapshot.atlas();
        RingSurfaceGpu.PackedMesh packed = null;
        RingSurfacePageKey.Layout layout = null;
        NativeImage[] wallImages = null;
        RingWallTexture.ContentKey nextWallTextureKey = null;
        try {
            if (shouldRebuild(inputs.sameAtlas(), inputs.hasMesh(), atlas.isComplete(), inputs.detailed(), preparedSnapshot.heightFingerprint(), inputs.fingerprint())) {
                var patch = workspace.work.meshInput(frame, RingSurfaceBuffers.PAGE_VERTICES, inputs.vertexColor(),
                        inputs.displayed() == null ? null : inputs.displayed().patch());
                RingSurfaceMesh.Mesh mesh = RingSurfaceMesh.build(atlas.geometry(), atlas, atlas.isComplete(), inputs.referenceY(), inputs.wallTopY(), inputs.savedStyle(), inputs.seed(), profile, quality.usesSplitSurface(), patch);
                packed = RingSurfaceGpu.packMesh(mesh, inputs.vertexColor());
                var keys = RingSurfacePageKey.compute(packed.data().vertexBuffer(), packed.vertexCount(), packed.uniqueCounts());
                layout = RingSurfacePageKey.Layout.resolve(mesh, keys, inputs.displayed());
                int wallColumns = Math.min(16384, profile.textureColumns());
                nextWallTextureKey = RingWallTexture.contentKey(atlas, inputs.savedStyle(), inputs.seed(), inputs.bottomY(), inputs.wallTopY(), wallColumns, inputs.palette());
                if (!nextWallTextureKey.equals(inputs.wallTextureKey())) {
                    wallImages = RingWallTexture.buildMipmapped(atlas, inputs.savedStyle(), inputs.seed(), inputs.bottomY(), inputs.wallTopY(), wallColumns, inputs.palette(), () -> generation != textureBuildGeneration);
                }
            }
            if (generation != textureBuildGeneration) throw new CancellationException("obsolete surface job");
            return new TextureBuild(preparedSnapshot, RingSurfaceGenerationFog.amount(source.completion(), preview != null),
                    workspace.build(frame, targetColumns, targetRows, generation,
                            () -> generation != textureBuildGeneration), packed, layout,
                    wallImages, nextWallTextureKey);
        } catch (RuntimeException | Error exception) {
            if (packed != null) packed.close();
            if (wallImages != null) for (NativeImage image : wallImages) image.close();
            throw exception;
        }
    }

    private static boolean shouldRebuild(boolean sameAtlas, boolean hasVertexBuffer, boolean detailed, boolean bufferedDetailed, long heightFingerprint, long bufferedHeightFingerprint) {
        return !sameAtlas || !hasVertexBuffer || detailed != bufferedDetailed || detailed && heightFingerprint != bufferedHeightFingerprint;
    }

    private static float updateTextureMorph(long nowNanos) {
        if (previousSurfaceTextureView == null || textureMorphStartedNanos == 0L) return 1.0F;
        float progress = progress(nowNanos - textureMorphStartedNanos);
        // Complete Atlas edits coalesce for up to ten seconds. Keep the spare across
        // several edits so updating a handful of rows doesn't allocate a full texture.
        boolean finishedInitialStream = surfaceCompletion >= 1.0F && previousSurfaceCompletion < 1.0F;
        long retention = surfaceCompletion >= 1.0F ? 30000000000L : 10000000000L;
        if (progress >= 1.0F && (finishedInitialStream || nowNanos - textureMorphStartedNanos >= retention)) {
            destroyPreviousSurfaceTexture();
            textureMorphStartedNanos = 0L;
        }
        return progress;
    }

    private static float progress(long elapsedNanos) {
        long durationNanos = 750000000L;
        if (elapsedNanos <= 0L) return 0.0F;
        if (elapsedNanos >= durationNanos) return 1.0F;
        double linear = (double) elapsedNanos / durationNanos;
        return (float) (linear * linear * linear * (linear * (linear * 6.0 - 15.0) + 10.0));
    }

    /**
     * Native texture images plus their immutable source content.
     */
    private record TextureBuild(RingSurfaceBuildSnapshot snapshot, float fog,
                                RingSurfaceStaging.Images images, RingSurfaceGpu.PackedMesh mesh,
                                RingSurfacePageKey.Layout layout,
                                NativeImage[] wallImages,
                                RingWallTexture.ContentKey wallTextureKey) implements AutoCloseable {
        @Override
        public void close() {
            try {
                images.close();
            } finally {
                try {
                    if (mesh != null) mesh.close();
                } finally {
                    if (wallImages != null) for (NativeImage image : wallImages) image.close();
                }
            }
        }
    }

    /**
     * Keeps the displayed ring intact while the render thread uploads one resource per pass.
     */
    private static final class StagedUpload implements AutoCloseable {
        final TextureBuild build;
        RingSurfaceBuffers mesh;
        GpuTexture surface;
        GpuTextureView surfaceView;
        RingSurfaceRowUpdates.Cursor rows, wallRows, pendingCopy;
        long transferred;
        String transferMode = "full";
        GpuTexture wall;
        GpuTextureView wallView;

        StagedUpload(TextureBuild build) {
            this.build = build;
        }

        boolean prepareNext() {
            boolean uploadedPage = false;
            if (build.mesh() != null) {
                var packed = build.mesh();
                if (mesh == null) mesh = new RingSurfaceBuffers(build.layout());
                long started = System.nanoTime();
                uploadedPage = mesh.uploadNext(packed.data().vertexBuffer(), vertexBuffer);
                if (uploadedPage) {
                    flagRenderStall("mesh GPU page upload", started);
                    if (System.nanoTime() - started >= 1000000L) return true;
                }
            }
            // One wall batch may share a frame with a cheap mesh page. Keep
            // the displayed mesh, wall and terrain untouched until all are ready.
            if (build.wallImages() != null && wallView == null) {
                long started = System.nanoTime();
                NativeImage[] images = build.wallImages();
                if (wall == null) {
                    int width = images[0].getWidth(), height = images[0].getHeight();
                    wall = RingSurfaceGpu.createSurfaceTexture(width, height, images.length);
                    wallRows = new RingSurfaceRowUpdates.Cursor(width, height, images.length);
                } else {
                    RingSurfaceGpu.uploadRows(wall, images, wallRows, RingSurfaceRowUpdates.WALL_UPLOAD_BUDGET);
                    if (wallRows.done()) wallView = RenderSystem.getDevice().createTextureView(wall);
                }
                flagRenderStall("wall texture GPU upload", started);
                return true;
            }
            if (uploadedPage) return true;
            var images = build.images();
            if (surface == null) {
                // Keep both sides of the displayed cross-fade immutable until it finishes.
                if (updateTextureMorph(System.nanoTime()) < 1.0F) return true;
                boolean complete = surfaceTexture != null && surfaceCompletion == 1F
                        && build.snapshot().atlas().isComplete() && bufferedWorldHash == build.snapshot().atlas().worldHash();
                if (complete && RingSurfaceRowUpdates.unchanged(surfaceHashes, images.hashes())) {
                    transferMode = "unchanged";
                    return false;
                }
                if (previousSurfaceTexture != null && RingSurfaceRowUpdates.compatible(previousHashes, images.hashes())) {
                    transferMode = "patches";
                    rows = new RingSurfaceRowUpdates.Cursor(previousHashes, images.hashes());
                    surface = previousSurfaceTexture;
                    surfaceView = previousSurfaceTextureView;
                    previousSurfaceTexture = null;
                    previousSurfaceTextureView = null;
                    previousHashes = null;
                } else {
                    destroyPreviousSurfaceTexture();
                    surface = RingSurfaceGpu.createSurfaceTexture(images.columns(), images.rows(), images.levels().length);
                    var patch = complete ? new RingSurfaceRowUpdates.Cursor(surfaceHashes, images.hashes()) : null;
                    if (patch != null && patch.smallPatchTexels() > 0) pendingCopy = patch;
                    else rows = new RingSurfaceRowUpdates.Cursor(null, images.hashes());
                    surfaceView = RenderSystem.getDevice().createTextureView(surface);
                }
                return true;
            }
            // Some drivers commit a new allocation on the first write.
            // Avoid issuing the full GPU copy in the same frame as allocation.
            if (pendingCopy != null) {
                long started = System.nanoTime();
                if (RingSurfaceGpu.copySurfaceTexture(surfaceTexture, surface, images.levels().length)) {
                    transferMode = "copied+patches";
                    rows = pendingCopy;
                } else {
                    rows = new RingSurfaceRowUpdates.Cursor(null, images.hashes());
                }
                pendingCopy = null;
                flagRenderStall("Atlas texture GPU copy", started);
                return true;
            }
            if (!rows.done()) {
                long started = System.nanoTime();
                transferred += RingSurfaceGpu.uploadRows(surface, images.levels(), rows, RingSurfaceRowUpdates.UPLOAD_BUDGET);
                flagRenderStall("Atlas texture GPU upload", started);
                return true;
            }
            return false;
        }

        void publish() {
            if (surface != null) {
                previousSurfaceTexture = surfaceTexture;
                previousSurfaceTextureView = surfaceTextureView;
                previousHashes = surfaceHashes;
                previousSurfaceCompletion = surfaceCompletion;
                surfaceTexture = surface;
                surfaceTextureView = surfaceView;
                surface = null;
                surfaceView = null;
                surfaceHashes = build.images().hashes();
                textureColumns = build.images().columns();
                textureRows = build.images().rows();
                surfaceCompletion = (float) build.snapshot().atlas().completion();
                textureMorphStartedNanos = previousSurfaceTexture == null ? 0L : System.nanoTime();
            }
            if (mesh != null) {
                int reused = mesh.finish(vertexBuffer);
                RingSurfaceBuffers retired = vertexBuffer;
                vertexBuffer = mesh;
                mesh = null;
                vertexCount = build.layout().vertexCount();
                layerOffsets = build.mesh().layerOffsets();
                bufferedMeshDetailed = build.snapshot().atlas().isComplete();
                bufferedMeshHeightFingerprint = build.snapshot().heightFingerprint();
                if (retired != null) retired.close();
            }
            if (wall != null) {
                if (wallTextureView != null) wallTextureView.close();
                if (wallTexture != null) wallTexture.close();
                wallTexture = wall;
                wallTextureView = wallView;
                wallTextureKey = build.wallTextureKey();
                wall = null;
                wallView = null;
            }
        }

        @Override
        public void close() {
            if (mesh != null) mesh.close();
            if (surfaceView != null) surfaceView.close();
            if (surface != null) surface.close();
            if (wallView != null) wallView.close();
            if (wall != null) wall.close();
            build.close();
        }
    }

    private record MeshInputs(int referenceY, int wallTopY, int vertexColor, boolean sameAtlas,
                              boolean hasMesh, boolean detailed, long fingerprint,
                              WallSettings savedStyle, long seed, int bottomY, int[] palette,
                              RingWallTexture.ContentKey wallTextureKey,
                              RingSurfacePageKey.Layout displayed) {
    }

    private static void flagRenderStall(String operation, long started) {
        long elapsed = System.nanoTime() - started;
        if (elapsed >= 16000000L) {
            RingWorldMod.LOGGER.warn("RingWorld render stall candidate: {} took {} ms", operation, String.format("%.2f", elapsed / 1000000.0));
        }
    }

    /**
     * A complete published scene, including the preceding side of its cross-fade.
     * Newer complete revisions may still be building; they do not invalidate
     * the coherent complete scene already displayed. Client-thread only.
     */
    public static boolean captureReady() {
        var atlas = DhAtlasSupport.displayedSource();
        return atlas != null && atlas.isComplete() && vertexBuffer != null && vertexCount > 0 && surfaceTexture != null && bufferedMeshDetailed && bufferedWorldHash == atlas.worldHash() && bufferedGeometry != null && bufferedGeometry.equals(ClientRingState.geometry()) && surfaceCompletion >= 1.0F && (previousSurfaceTextureView == null || previousSurfaceCompletion >= 1.0F);
    }

    public static boolean displayReady() {
        return vertexBuffer != null && surfaceTexture != null && pendingTextureBuild == null && stagedUpload == null && bufferedAtlasRevision == DhAtlasSupport.revision();
    }

    public static void clear() {
        RingCloudRing.release();
        DhAtlasSupport.clear();
        teleportCoverage.clear();
        textureBuildGeneration++;
        if (staging != null) staging.close();
        staging = null;
        CompletableFuture<TextureBuild> abandonedBuild = pendingTextureBuild;
        if (abandonedBuild != null) abandonedBuild.thenAccept(TextureBuild::close);
        pendingTextureBuild = null;
        if (stagedUpload != null) {
            stagedUpload.close();
            stagedUpload = null;
        }
        if (vertexBuffer != null) vertexBuffer.close();
        vertexBuffer = null;
        vertexCount = 0;
        layerOffsets = null;
        destroySurfaceTexture();
        bufferedGeometry = null;
        bufferedWorldHash = 0L;
        bufferedAtlasRevision = -1;
        bufferedMeshDetailed = false;
        bufferedMeshHeightFingerprint = RingSurfaceBuildSnapshot.NO_DETAILED_HEIGHT_FINGERPRINT;
        projectionDiagnosticWorldHash = Long.MIN_VALUE;
    }

    private static void destroySurfaceTexture() {
        if (wallTextureView != null) wallTextureView.close();
        wallTextureView = null;
        if (wallTexture != null) wallTexture.close();
        wallTexture = null;
        wallTextureKey = null;
        destroyPreviousSurfaceTexture();
        if (surfaceTextureView != null) surfaceTextureView.close();
        surfaceTextureView = null;
        if (surfaceTexture != null) surfaceTexture.close();
        surfaceTexture = null;
        surfaceHashes = null;
        surfaceCompletion = 0.0F;
        previousSurfaceCompletion = 0.0F;
        textureMorphStartedNanos = 0L;
    }

    private static void destroyPreviousSurfaceTexture() {
        if (previousSurfaceTextureView != null) previousSurfaceTextureView.close();
        previousSurfaceTextureView = null;
        if (previousSurfaceTexture != null) previousSurfaceTexture.close();
        previousSurfaceTexture = null;
        previousHashes = null;
    }
}
