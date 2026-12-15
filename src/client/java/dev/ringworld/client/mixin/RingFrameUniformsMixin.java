package dev.ringworld.client.mixin;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import dev.ringworld.client.ClientRingState;
import dev.ringworld.client.RingAtlasLightTuning;
import dev.ringworld.client.RingDistortionTuning;
import dev.ringworld.client.config.RingWorldClientConfig;
import dev.ringworld.client.render.*;
import dev.ringworld.config.RingWorldConfig;
import dev.ringworld.world.RingCloudBounds;
import dev.ringworld.world.RingGeometry;
import dev.ringworld.world.RingRenderProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.system.MemoryStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;

/**
 * Publishes RingWorld-owned uniforms without replacing Minecraft's Globals.
 */
@Mixin(GameRenderer.class)
public abstract class RingFrameUniformsMixin implements RingRenderUniforms.SkyViewSource {
    //vec4 = 16, float = 4
    @Unique
    private static final int RINGWORLD_GLOBALS_SIZE = new Std140SizeCalculator()
            .putIVec4()
            .putVec4()
            .putVec4()
            .putVec4()
            .putVec4()
            .putVec4()
            .putVec4()
            .putVec4()
            .putVec4()
            .putVec4()
            .putVec4()
            .putVec4()
            .putFloat()
            .get();

    @Unique
    private static final Identifier RINGWORLD_BLOCK_ATLAS = net.minecraft.data.AtlasIds.BLOCKS;
    @Unique
    private static final Identifier RINGWORLD_WATER_STILL = Identifier.withDefaultNamespace("block/water_still");
    @Unique
    private static final Identifier RINGWORLD_WATER_FLOW = Identifier.withDefaultNamespace("block/water_flow");

    @Unique
    private GpuBuffer buffer;
    @Unique
    private GpuBuffer skyBuffer;
    @Unique
    private final RingUniformCache mainContents = new RingUniformCache(RINGWORLD_GLOBALS_SIZE);
    @Unique
    private RingUniformCache skyContents;

    @Unique
    private static void waterBounds(Std140Builder builder, Minecraft client, Identifier texture, boolean active) {
        // Resolve from the current atlas each update so resource reloads cannot
        // leave stale UVs. Missing sprites disable matching instead of tagging others.
        var sprite = active ? client.getAtlasManager().getAtlasOrThrow(RINGWORLD_BLOCK_ATLAS).getSprite(texture) : null;
        if (sprite == null || !sprite.contents().name().equals(texture)) {
            builder.putVec4(-1.0F, -1.0F, -1.0F, -1.0F);
        } else {
            RingShaderContract.putWaterSpriteBounds(builder, sprite.getU0(), sprite.getV0(), sprite.getU1(), sprite.getV1());
        }
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void allocateOwnUniforms(CallbackInfo ci) {
        buffer = RenderSystem.getDevice().createBuffer(() -> "RingWorld render uniforms", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, RINGWORLD_GLOBALS_SIZE);
        RingRenderUniforms.publish(buffer);
    }

    @Inject(method = "close", at = @At("HEAD"))
    private void closeOwnUniforms(CallbackInfo ci) {
        RingRenderUniforms.clear(buffer);
        if (buffer != null) buffer.close();
        if (skyBuffer != null) skyBuffer.close();
    }

    @Inject(method = "render", at = @At("HEAD"))
    private void publishLayout(CallbackInfo ci) {
        var config = ClientRingState.config();
        RingGeometry geometry = ClientRingState.geometry();
        Minecraft client = Minecraft.getInstance();
        var camera = client.gameRenderer.mainCamera();
        float teleportCover = geometry == null || client.getCameraEntity() == null ? 0.0F : RingSurfaceTextureRenderer.teleportCoverage(client, geometry, camera);
        writeView(buffer, mainContents, client, client.level, config, camera.position(), teleportCover);
    }

    @Override
    public GpuBuffer ringworld$skyViewBuffer(ClientLevel world, RingSkyView view) {
        if (skyBuffer == null) {
            skyContents = new RingUniformCache(RINGWORLD_GLOBALS_SIZE);
            skyBuffer = RenderSystem.getDevice().createBuffer(() -> "RingWorld alternate sky view", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, RINGWORLD_GLOBALS_SIZE);
        }
        // The main camera owns the cold-teleport tracker. Other views use the normal handoff.
        writeView(skyBuffer, skyContents, Minecraft.getInstance(), world, ClientRingState.config(), view.eye(), 0);
        return skyBuffer;
    }

    @Unique
    private static void writeView(GpuBuffer buffer, RingUniformCache contents, Minecraft client, ClientLevel world, RingWorldConfig config, Vec3 eye, float teleportCover) {
        var geometry = Optional.ofNullable(config).map(RingWorldConfig::geometry).orElse(null);
        int active = geometry == null ? 0 : 1;
        int circumference = geometry == null ? 0 : geometry.circumferenceBlocks();
        int ringWidth = geometry == null ? 0 : geometry.widthBlocks();
        int wallHeight = geometry == null ? 0 : config.wallSettings().height();

        float surfaceReferenceY = geometry == null ? 0.0F : RingGeometry.SURFACE_Y;
        int worldBottomY = active == 1 && world != null ? world.getMinY() : -64;
        float wallTopY = active == 1 ? worldBottomY + wallHeight : 0.0F;
        float cloudBaseY = active == 1 ? (worldBottomY + wallHeight + RingWorldClientConfig.get().cloudHeightOffset()) : 0.0F;
        float physicalCenterY = geometry == null ? 0.0F : (float) geometry.physicalCenterY();

        float minWidthZ = geometry == null ? 0.0F : geometry.minWidthZ();
        float maxWidthZExclusive = geometry == null ? 0.0F : geometry.maxWidthZ() + 1.0F;
        float viewDistanceBlocks = active == 1 ? client.options.getEffectiveRenderDistance() * 16.0F : 0.0F;
        RingRenderProfile profile = geometry == null ? null : RingWorldClientConfig.get().renderProfile(geometry, viewDistanceBlocks);
        RingCloudBounds cloudBounds = geometry == null ? null : RingCloudBounds.betweenInnerRimFaces(geometry, config.wallSettings().thickness());
        var atlasLight = RingAtlasLightTuning.profile();

        try (MemoryStack stack = MemoryStack.stackPush()) {
            var builder = Std140Builder.onStack(stack, RINGWORLD_GLOBALS_SIZE)
                    // RingWorldLayout
                    .putIVec4(active, circumference, ringWidth, wallHeight)
                    // RingWorldVertical
                    .putVec4(surfaceReferenceY, wallTopY, cloudBaseY, physicalCenterY)
                    // RingWorldRender
                    .putVec4(minWidthZ, maxWidthZExclusive, teleportCover, viewDistanceBlocks)
                    // RingWorldHandoff
                    .putVec4(profile == null ? 0.0F : (float) profile.liveFadeStartBlocks(), profile == null ? 0.0F : (float) profile.liveFadeEndBlocks(), profile == null ? 0.0F : (float) profile.proxyFadeStartBlocks(), profile == null ? 0.0F : (float) profile.proxyFadeEndBlocks())
                    // RingWorldDetail
                    .putVec4(profile == null ? 0.0F : (float) profile.detailStartBlocks(), profile == null ? 0.0F : (float) profile.detailEndBlocks(),
                            // Start clear; haze grows continuously beyond the handoff.
                            profile == null ? 0.0F : 1.0F, profile == null ? 0.0F : (float) profile.revealFar())
                    // RingWorldAtmosphere
                    .putVec4(profile == null ? 0.0F : (float) profile.hazeNear(), profile == null ? 0.0F : (float) profile.hazeFar(), profile == null ? 0.0F : (float) profile.hazeExponent(), profile == null ? 0.0F : (float) profile.cloudFadeStartBlocks())
                    // RingWorldAtmosphere2
                    .putVec4(profile == null ? 0.0F : (float) profile.cloudFadeEndBlocks(), profile == null || world == null ? 0.0F : world.getRainLevel(client.getDeltaTracker().getGameTimeDeltaPartialTick(false)), cloudBounds == null ? 0.0F : (float) cloudBounds.minimumZ(), cloudBounds == null ? 0.0F : (float) cloudBounds.maximumZ())
                    // RingWorldAtlasLight
                    .putVec4(atlasLight.shaderMode(), atlasLight.falloffExponent(), atlasLight.peakStrength(), config == null ? 1 : config.skySettings().skyType().ordinal() + 1);
            // RingWorldWaterStill
            waterBounds(builder, client, RINGWORLD_WATER_STILL, active == 1 && world != null);
            // RingWorldWaterFlow
            waterBounds(builder, client, RINGWORLD_WATER_FLOW, active == 1 && world != null);
            // Uploaded correction parameters are independent of camera Y.
            // The shared shader reads the actual camera from vanilla Globals.
            var distortion = geometry == null ? null : RingDistortionTuning.projection(geometry, Vec3.ZERO);
            // RingWorldDistortion
            builder.putVec4(geometry != null && RingDistortionTuning.enabled() ? 1.0F : 0.0F, distortion == null ? 0.0F : (float) distortion.coreBlocks(), distortion == null ? 0.0F : (float) distortion.blendEnd(), distortion == null ? 0.0F : (float) distortion.referenceRadius());
            // RingWorldWaterChart
            builder.putVec4(geometry == null ? 0F : (float) geometry.wrapX(eye.x), (float) eye.z, RingSurfaceTextureRenderer.waterSurface() == null ? 0F : 1F, 0F);

            builder.putFloat(config == null ? 0 : RingWorldClientConfig.get().cloudFade());

            var data = builder.get();
            if (!contents.matches(data)) {
                RingSurfaceGpu.writeBuffer(buffer.slice(), data.duplicate());
                contents.record(data);
            }
        }
    }
}
