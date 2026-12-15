package dev.ringworld.client;

import dev.ringworld.client.config.RingWorldClientConfig;
import dev.ringworld.world.RingGeometry;
import dev.ringworld.world.RingNearbyProjection;
import dev.ringworld.world.RingObjectTransform;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

/**
 * Session-local nearby block correction; default on, with no resource reload.
 */
public final class RingDistortionTuning {
    public static boolean enabled() {
        return chunks() > 0;
    }

    public static int chunks() {
        return RingWorldClientConfig.get().distortionChunks();
    }

    public static RingNearbyProjection projection(RingGeometry geometry, Vec3 camera) {
        Minecraft client = Minecraft.getInstance();
        double top = client.level == null ? 320.0 : client.level.getMinY() + client.level.getHeight();
        return RingNearbyProjection.create(geometry, camera.y, top, chunks());
    }

    public static Vec3 centerDirection(RingGeometry geometry, Vec3 camera) {
        return enabled() ? new Vec3(0, projection(geometry, camera).cameraRadius(), -camera.z).normalize() : geometry.directionToRingCenter(camera);
    }

    public static RingObjectTransform object(RingGeometry geometry, Vec3 camera, double x, double y, double z) {
        return enabled() ? projection(geometry, camera).object(camera, x, y, z) : fromCameraRelative(geometry, camera, x, y, z);
    }

    public static RingObjectTransform fromCameraRelative(RingGeometry geometry, Vec3 cameraIntrinsicPosition, double relativeX, double relativeY, double relativeZ) {
        Vec3 anchor = cameraIntrinsicPosition.add(relativeX, relativeY, relativeZ);
        return new RingObjectTransform(geometry.toCameraLocal(anchor, cameraIntrinsicPosition), geometry.tangentFrameAngle(cameraIntrinsicPosition.x, anchor.x), geometry.physicalRadiusAt(anchor.y) / geometry.radius());
    }
}
