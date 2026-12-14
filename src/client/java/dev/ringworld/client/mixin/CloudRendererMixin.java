package dev.ringworld.client.mixin;

import dev.ringworld.client.ClientRingState;
import dev.ringworld.client.config.RingWorldClientConfig;
import dev.ringworld.client.render.RingCloudFrame;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.CloudRenderer;
import net.minecraft.core.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.ByteBuffer;

/**
 * Keep CPU cloud faces/offsets on the same dynamic deck as the curved shader.
 */
@Mixin(CloudRenderer.class)
public abstract class CloudRendererMixin {
    @Unique
    private boolean curvedFaces;

    @Shadow
    public abstract void markForRebuild();

    @Shadow
    private void encodeFace(ByteBuffer faces, int x, int z, Direction direction, int flags) {
        throw new AssertionError();
    }

    @Inject(method = "prepare(ILnet/minecraft/client/CloudStatus;FILnet/minecraft/world/phys/Vec3;JF)V", at = @At("HEAD"))
    private void invalidateFacePolicy(CallbackInfo ci) {
        boolean curved = ClientRingState.geometry() != null;
        if (curved != curvedFaces) markForRebuild();
        curvedFaces = curved;
    }

    /**
     * Experiment 2026-11-22: hand this frame's cloud inputs to the distant cloud ring.
     */
    @Inject(method = "prepare(ILnet/minecraft/client/CloudStatus;FILnet/minecraft/world/phys/Vec3;JF)V", at = @At("HEAD"))
    private void captureCloudFrame(int color, CloudStatus status, float height, int range, net.minecraft.world.phys.Vec3 camera, long gameTime, float partialTick, CallbackInfo ci) {
        RingCloudFrame.capture(color, status != CloudStatus.OFF, range, gameTime, partialTick);
    }

    @ModifyVariable(method = "prepare(ILnet/minecraft/client/CloudStatus;FILnet/minecraft/world/phys/Vec3;JF)V", at = @At("HEAD"), argsOnly = true, name = "bottomY")
    private float dynamicCloudHeight(float vanillaHeight) {
        Minecraft client = Minecraft.getInstance();
        var config = ClientRingState.config();
        if (ClientRingState.geometry() == null || client.level == null || config == null) return vanillaHeight;
        return client.level.getMinY() + config.wallSettings().height() + RingWorldClientConfig.get().cloudHeightOffset();
    }

    @Inject(method = "buildExtrudedCell", at = @At("HEAD"))
    private void keepCurvedCaps(@Coerce Object relativeCameraPos, ByteBuffer faces, int x, int z, long cell, CallbackInfo ci) {
        if (!curvedFaces) return;
        // This private enum has identical names on all supported source ABIs.
        // A curved distant cell can be above the eye while its near deck is below.
        // Add only the cap vanilla omits; retain its other faces and inside flags.
        String side = ((Enum<?>) relativeCameraPos).name();
        if (side.equals("BELOW_CLOUDS")) encodeFace(faces, x, z, Direction.UP, 0);
        else if (side.equals("ABOVE_CLOUDS")) encodeFace(faces, x, z, Direction.DOWN, 0);
    }

    @ModifyVariable(method = "prepare(ILnet/minecraft/client/CloudStatus;FILnet/minecraft/world/phys/Vec3;JF)V", at = @At("STORE"), name = "relativeBottomY")
    private float dontCull(float relativeBottomY) {
        return 0;
    }
}
