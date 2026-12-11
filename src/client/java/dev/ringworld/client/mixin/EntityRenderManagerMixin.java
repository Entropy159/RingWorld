package dev.ringworld.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.ringworld.client.ClientRingState;
import dev.ringworld.client.render.RingRenderAnchor;
import dev.ringworld.world.RingGeometry;
import dev.ringworld.world.RingObjectTransform;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Applies the ring transform at the common entity-model translation point. */
@Mixin(EntityRenderDispatcher.class)
abstract class EntityRenderManagerMixin {
    // Records the interpolated position of the entity's render anchor (one a mod
    // registered, else the root vehicle of a passenger) so submit can warp the
    // entity rigidly with it.
    @Inject(method = "extractEntity", at = @At("RETURN"))
    private <E extends Entity> void ringworld$captureRenderAnchor(E entity, float partialTick,
                                                                 CallbackInfoReturnable<EntityRenderState> cir) {
        if (!(cir.getReturnValue() instanceof RingRenderAnchor.Holder holder)) return;
        Vec3 anchorPosition = null;
        boolean cameraGroup = false;
        if (ClientRingState.geometry() != null) {
            Entity anchor = RingRenderAnchor.resolve(entity);
            if (anchor != null && anchor.level() == entity.level()) {
                anchorPosition = anchor.getPosition(partialTick);
            }
            // The camera's own vehicle and everything on it: one rigid group.
            Entity cameraAnchor = RingRenderAnchor.cameraAnchor(
                    net.minecraft.client.Minecraft.getInstance().getCameraEntity(),
                    entity.level().getGameTime(), partialTick);
            if (cameraAnchor != null && cameraAnchor.level() == entity.level()) {
                if (entity == cameraAnchor) {
                    anchorPosition = entity.getPosition(partialTick);
                    cameraGroup = true;
                } else if (anchor == cameraAnchor && anchorPosition != null) {
                    cameraGroup = true;
                }
            }
        }
        holder.ringworld$setRenderAnchor(anchorPosition);
        holder.ringworld$setCameraGroup(cameraGroup);
    }

    @Redirect(
            method = "submit",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(DDD)V", ordinal = 0))
    private void ringworld$translateEntity(PoseStack matrices, double x, double y, double z,
                                            EntityRenderState state, CameraRenderState cameraState,
                                            double originalX, double originalY, double originalZ,
                                            PoseStack originalMatrices, SubmitNodeCollector queue) {
        RingGeometry geometry = ClientRingState.geometry();
        if (geometry == null || cameraState.pos == null) {
            matrices.translate(x, y, z);
            return;
        }
        if (state instanceof RingRenderAnchor.Holder holder && holder.ringworld$renderAnchor() != null) {
            Vec3 anchorPosition = holder.ringworld$renderAnchor();
            Vec3 offset = RingRenderAnchor.entityOffset(geometry, cameraState.pos, anchorPosition, x, y, z);
            if (offset != null) {
                // Rigid attachment: the anchor's warp, then the entity's unwarped
                // offset from the anchor inside the anchor's tangent frame. Without
                // this an entity on a vehicle high above the surface is drawn with
                // its X offset scaled by r/R and drifts across the deck.
                RingObjectTransform anchorTransform =
                        RingRenderAnchor.anchorTransform(geometry, cameraState.pos, anchorPosition);
                Vec3 anchorLocal = anchorTransform.cameraLocalPosition();
                double angle = anchorTransform.tangentAngleRadians();
                if (holder.ringworld$cameraGroup()) {
                    // High above the world the camera's own group is drawn at its
                    // plain offset from the camera (see RingRenderAnchor.warpWeight).
                    net.minecraft.client.multiplayer.ClientLevel level =
                            net.minecraft.client.Minecraft.getInstance().level;
                    double top = level == null ? 320.0 : level.getMinY() + level.getHeight();
                    double weight = RingRenderAnchor.warpWeight(anchorPosition.y, top);
                    if (weight < 1.0) {
                        // Plain camera-relative position of the anchor: entity minus offset.
                        double plainX = x - offset.x, plainY = y - offset.y, plainZ = z - offset.z;
                        anchorLocal = new Vec3(
                                plainX + (anchorLocal.x - plainX) * weight,
                                plainY + (anchorLocal.y - plainY) * weight,
                                plainZ + (anchorLocal.z - plainZ) * weight);
                        angle *= weight;
                    }
                }
                matrices.translate(anchorLocal.x, anchorLocal.y, anchorLocal.z);
                matrices.rotate(Axis.ZP.rotation((float)angle));
                matrices.translate(offset.x, offset.y, offset.z);
                return;
            }
        }
        RingObjectTransform transform = dev.ringworld.client.RingDistortionTuning.object(
                geometry, cameraState.pos, x, y, z);
        Vec3 localPosition = transform.cameraLocalPosition();
        matrices.translate(localPosition.x, localPosition.y, localPosition.z);
        // Entity renderers apply their normal yaw/pose transforms after this
        // common translation. Rotating here makes those transforms operate in
        // the entity's own tangent frame while the local player remains at a
        // zero-angle frame and therefore keeps vanilla controls unchanged.
        matrices.rotate(Axis.ZP.rotation((float)transform.tangentAngleRadians()));
    }
}
