package dev.ringworld.client.mixin;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import dev.ringworld.client.ClientRingState;
import dev.ringworld.client.RingLocalClock;
import dev.ringworld.client.render.RingCloudRing;
import dev.ringworld.client.render.RingSkyView;
import dev.ringworld.client.render.RingSurfaceTextureRenderer;
import dev.ringworld.config.SkySettings;
import dev.ringworld.world.RingGeometry;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.SkyRenderer;
import net.minecraft.client.renderer.state.level.SkyRenderState;
import net.minecraft.util.ARGB;
import net.minecraft.world.level.MoonPhase;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Fixed toned sun plus the active texture-backed complete-ring surface.
 */
@Mixin(SkyRenderer.class)
public abstract class SkyRenderingMixin {
    @Unique
    private static final RenderPipeline CELESTIAL_OVERLAY = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
            .withBindGroupLayout(BindGroupLayouts.PROJECTION)
            .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withLocation("pipeline/celestial_overlay")
            .withVertexShader("core/position_tex")
            .withFragmentShader("core/position_tex")
            .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX)
            .withPrimitiveTopology(PrimitiveTopology.QUADS)
            .build());

    @Shadow
    @Final
    private RenderTarget renderTarget;

    @Invoker("renderSun")
    protected abstract void invokeRenderSun(RenderPass pass, float alpha, PoseStack matrices);

    @Unique
    private RingSkyView centeredSunView;

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void updateFixedSky(ClientLevel world, float tickProgress, Camera camera, SkyRenderState state, CallbackInfo ci) {
        RingSkyView view = RingSkyView.capture(world, camera, tickProgress);
        ((RingSkyView.Holder) state).ringworld$view(view);
        var config = ClientRingState.config();
        if (view == null || config == null) return;
        RingGeometry geometry = view.geometry();
        if (RingLocalClock.orbitalActive()) {
            // Orbital day (experiment 2026-11-22): the clock already reports local time at the
            // camera, and vanilla's sky axis (world Z) is the ring's axis, so the sun and the
            // stars turn together about it. Use a linear angle rather than vanilla's eased
            // sun_angle track so the sun matches the distant terminator exactly
            // (RingOrbitalDay; noon = 0, rising toward +X like vanilla).
            double local = Math.floorMod(world.getDefaultClockTime(), 24000L) + tickProgress;
            float angle = (float) (2.0 * Math.PI * (local - 6000.0) / 24000.0);
            state.sunAngle = angle;
            state.moonAngle = angle;
        } else {
            state.sunAngle = 0;
            state.moonAngle = 0;
        }
        state.starAngle = (float) -geometry.angleAt(camera.position().x);
        state.sunriseAndSunsetColor = new Vector4f();
        SkySettings skyProfile = config.skySettings();
        state.skyColor = skyProfile.skyType().getSkyColor(state.skyColor);
        state.starBrightness = skyProfile.skyType().getStarBrightness(state.starBrightness);
        // FogRenderer clears to the live backdrop. Flat sky discs would
        // reintroduce a horizontal boundary over that continuous background.
        state.shouldRenderDarkDisc = false;
    }

    @Inject(method = {"renderSkyDisc", "renderDarkDisc", "renderSunriseAndSunset"}, at = @At("HEAD"), cancellable = true)
    private void ringworld$hideFlatSky(CallbackInfo ci) {
        if (RingSkyView.current() != null) ci.cancel();
    }

    @Inject(method = "renderMoon", at = @At("HEAD"), cancellable = true)
    private void ringworld$hideMoon(RenderPass pass, MoonPhase phase, float alpha, PoseStack matrices, CallbackInfo ci) {
        if (RingSkyView.current() != null) ci.cancel();
    }

    @Inject(method = "renderSun", at = @At("HEAD"), cancellable = true)
    private void ringworld$hideCameraRelativeSun(RenderPass pass, float alpha, PoseStack matrices, CallbackInfo ci) {
        RingSkyView view = RingSkyView.current();
        if (view != null && view != centeredSunView) {
            ci.cancel();
        }
    }

    @ModifyConstant(method = "renderSun", constant = @Constant(floatValue = 30.0F), require = 1)
    private float ringworld$shrinkCenteredSun(float vanillaHalfWidth) {
        RingSkyView view = RingSkyView.current();
        return view != null && view.settings().sunWidth() >= 0 ? view.settings().sunWidth() : vanillaHalfWidth;
    }

    @ModifyArg(method = "renderSun", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/DynamicGpuData;writeTransform(Lorg/joml/Matrix4f;Lorg/joml/Vector4f;)Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;"), index = 1)
    private Vector4f ringworld$tintCenteredSun(Vector4f vanillaColor) {
        RingSkyView view = RingSkyView.current();
        if (view == null) {
            return vanillaColor;
        }
        int sunColor = view.settings().sunTintColor().getRGB();
        if (sunColor == 0) {
            return vanillaColor;
        }
        return new Vector4f(ARGB.red(sunColor) / 255f, ARGB.green(sunColor) / 255f, ARGB.blue(sunColor) / 255f, vanillaColor.w() * ARGB.alpha(sunColor) / 255f);
    }

    // 26.3 batches vanilla sky draws in one pass. Wait until it has closed
    // before the Atlas uploads/draws and the final centered sun pass.
    @Inject(method = "render", at = @At("TAIL"))
    private void ringworld$renderRingAndSun(GpuBufferSlice skyFog, SkyRenderState state, CallbackInfo ci) {
        PoseStack matrices = new PoseStack();
        float alpha = state.rainBrightness;
        RingSkyView view = RingSkyView.current();
        if (view == null) return;

        boolean orbital = RingLocalClock.orbitalActive();
        if (orbital) {
            ringworld$drawSun(view, alpha, matrices, state.sunAngle, true);
        }

        if (RingSurfaceTextureRenderer.render(renderTarget, matrices, view, alpha, state.skyColor)) {
            RingCloudRing.render(renderTarget, matrices, view, state.skyColor);
        }

        if (!orbital) ringworld$drawSun(view, alpha, matrices, 0.0F, false);
    }

    @Unique
    private void ringworld$drawSun(RingSkyView view, float alpha, PoseStack matrices, float sunAngle, boolean orbital) {
        matrices.pushPose();
        if (orbital) {
            matrices.rotate(Axis.YP.rotationDegrees(-90.0F));
            if (!view.settings().accurateSunAngle()) {
                matrices.rotate(Axis.ZP.rotationDegrees(view.settings().sunAngleZ()));
            }
            matrices.rotate(Axis.YP.rotationDegrees(view.settings().sunAngleY()));
            matrices.rotate(Axis.XP.rotation(sunAngle));
            if (view.settings().accurateSunAngle()) {
                matrices.rotate(Axis.ZP.rotationDegrees(view.settings().sunAngleZ()));
            }
        } else {
            matrices.rotate(Axis.XP.rotation(view.starTilt()));
            matrices.rotate(Axis.YP.rotationDegrees(-90.0F));
        }
        RingSkyView previous = centeredSunView;
        centeredSunView = view;
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        try (RenderPass pass = encoder.createRenderPass(() -> "RingWorld centered sun", renderTarget.getColorTextureView(), Optional.empty(), renderTarget.getDepthTextureView(), OptionalDouble.empty())) {
            invokeRenderSun(pass, alpha, matrices);
        } finally {
            centeredSunView = previous;
        }
        encoder.submit();
        matrices.popPose();
    }

    @ModifyArg(method = "drawCelestialBody", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;getCompiledPipeline(Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;)Lcom/mojang/renderpearl/api/pipeline/CompiledRenderPipeline;"))
    private RenderPipeline useNewPipeline(RenderPipeline pipeline) {
        return CELESTIAL_OVERLAY;
    }
}
