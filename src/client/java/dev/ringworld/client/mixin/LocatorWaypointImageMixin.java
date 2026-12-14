package dev.ringworld.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.ringworld.client.ClientRingState;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Locator bar across the seam: block- and chunk-precision waypoints carry canonical X, so a
 * player a few blocks past the seam read as ~a whole circumference away and the dot pointed
 * the long way round (and the up/down arrow projected a point on the far side of the ring).
 * Use the waypoint image nearest the camera for yaw, pitch and dot size.
 */
@Mixin(targets = {"net.minecraft.world.waypoints.TrackedWaypoint$Vec3iWaypoint", "net.minecraft.world.waypoints.TrackedWaypoint$ChunkWaypoint"})
public abstract class LocatorWaypointImageMixin {
    @ModifyReturnValue(method = "position", at = @At("RETURN"))
    private Vec3 ringPos(Vec3 original) {
        if (original == null) {
            return null;
        }
        var geometry = ClientRingState.geometry();
        var camera = Minecraft.getInstance().gameRenderer.mainCamera().position();
        if (geometry != null) {
            return geometry.toCameraLocal(original, camera).add(camera);
        }
        return original;
    }

    @Redirect(method = "distanceSquared", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;distanceToSqr(Lnet/minecraft/world/phys/Vec3;)D"))
    private double realDistance(Entity instance, Vec3 pos) {
        var geometry = ClientRingState.geometry();
        if (geometry != null) {
            double dx = geometry.shortestCircumferenceDelta(instance.getX(), pos.x);
            double dy = instance.getY() - pos.y;
            double dz = instance.getZ() - pos.z;
            return dx * dx + dy * dy + dz * dz;
        }
        return instance.distanceToSqr(pos);
    }
}
