package dev.ringworld.client.mixin.compat;

//? if sodium {

import dev.ringworld.client.ClientRingState;
import dev.ringworld.client.render.RingRenderView;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Converts canonical visibility bounds through the same immutable CPU view as vanilla.
 */
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.viewport.Viewport", remap = false)
public abstract class SodiumViewportMixin {
    @Unique
    private RingRenderView view;
    @Unique
    private FrustumIntersection frustum;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void capture(@Coerce Object frustum, Vector3d position, CallbackInfo ci) {
        var geometry = ClientRingState.geometry();
        if (geometry != null && frustum instanceof SodiumSimpleFrustumAccessor accessor) {
            view = RingRenderView.capture(geometry, new Vec3(position.x, position.y, position.z));
            this.frustum = accessor.getFrustum();
        }
    }

    @Unique
    private boolean visible(double x, double y, double z, double size) {
        AABB box = view.bounds(new AABB(x - size, y - size, z - size, x + size, y + size, z + size));
        return frustum.testAab((float) box.minX, (float) box.minY, (float) box.minZ, (float) box.maxX, (float) box.maxY, (float) box.maxZ);
    }

    @Inject(method = "isBoxVisible", at = @At("HEAD"), cancellable = true)
    private void section(int x, int y, int z, CallbackInfoReturnable<Boolean> cir) {
        if (view != null) cir.setReturnValue(visible(x, y, z, 9.125));
    }

    @Inject(method = "isBoxVisibleLooser", at = @At("HEAD"), cancellable = true)
    private void loose(int x, int y, int z, CallbackInfoReturnable<Boolean> cir) {
        if (view != null) cir.setReturnValue(visible(x, y, z, 10.125));
    }

    @Inject(method = "isBoxVisibleDirect", at = @At("HEAD"), cancellable = true)
    private void box(float x, float y, float z, float size, CallbackInfoReturnable<Boolean> cir) {
        if (view != null) {
            var camera = view.camera();
            cir.setReturnValue(visible(x + camera.x, y + camera.y, z + camera.z, size));
        }
    }

    @Inject(method = "getBoxIntersectionDirect", at = @At("HEAD"), cancellable = true)
    private void intersection(float x, float y, float z, float size, CallbackInfoReturnable<Integer> cir) {
        if (view != null) {
            var camera = view.camera();
            // A curved parent cannot mark its flat children wholly inside.
            cir.setReturnValue(visible(x + camera.x, y + camera.y, z + camera.z, size) ? FrustumIntersection.INTERSECT : FrustumIntersection.OUTSIDE);
        }
    }
}
//?}