package dev.ringworld.client.render;

import dev.ringworld.api.RingAxis;
import dev.ringworld.world.RingGeometry;
import dev.ringworld.world.RingObjectTransform;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Rigid entity warp around a render anchor (see {@code RingAxis.registerRenderAnchor}).
 * The anchor's interpolated position is captured when the entity's render state is
 * extracted; at submit time the entity is placed at the anchor's warp plus its
 * unwarped offset from the anchor, rotated by the anchor's tangent frame.
 */
public final class RingRenderAnchor {
    /** Offsets larger than this are treated as stale or unrelated and ignored. */
    public static final double MAX_ANCHOR_OFFSET = 512.0;

    private RingRenderAnchor() { }

    /**
     * Render anchor of {@code entity}: the first registered anchor
     * ({@link RingAxis#renderAnchor}), else, for a passenger, its root vehicle, so
     * riders (on a happy ghast, a boat, a horse) are drawn rigidly attached to what
     * they ride. {@code null} for an entity that rides nothing and that no
     * registered anchor claims. Registered anchors take priority.
     */
    @Nullable
    public static Entity resolve(Entity entity) {
        Entity anchor = RingAxis.renderAnchor(entity);
        if (anchor != null || !entity.isPassenger()) return anchor;
        Entity root = entity.getRootVehicle();
        return root == entity ? null : root;
    }

    /** Implemented on {@code EntityRenderState} by a mixin. */
    public interface Holder {
        void ringworld$setRenderAnchor(@Nullable Vec3 interpolatedAnchorPosition);

        @Nullable
        Vec3 ringworld$renderAnchor();

        /** True for the camera's own anchor and everything anchored to it. */
        void ringworld$setCameraGroup(boolean cameraGroup);

        boolean ringworld$cameraGroup();
    }

    /** Height above the world top over which the camera's group goes from warped to rigid. */
    public static final double RIGID_BLEND_BLOCKS = 64.0;

    private static Entity cachedCamera;
    private static Entity cachedCameraAnchor;
    private static long cachedGameTime = Long.MIN_VALUE;
    private static float cachedPartialTick = Float.NaN;

    /**
     * Render anchor of the camera entity, resolved once per frame. Entities in
     * the camera's group (this anchor and everything anchored to it) are drawn
     * rigidly around the camera high above the world, see {@link #warpWeight}.
     */
    @Nullable
    public static Entity cameraAnchor(@Nullable Entity camera, long gameTime, float partialTick) {
        if (camera == null) return null;
        if (camera != cachedCamera || gameTime != cachedGameTime || partialTick != cachedPartialTick) {
            cachedCamera = camera;
            cachedGameTime = gameTime;
            cachedPartialTick = partialTick;
            Entity anchor = resolve(camera);
            cachedCameraAnchor = anchor != null && !anchor.isRemoved() ? anchor : null;
        }
        return cachedCameraAnchor;
    }

    /**
     * How much of the ring warp the camera's own group keeps at anchor height
     * {@code anchorY}: 1 at or below the world top, where the vehicle must line
     * up with warped blocks (a dock), falling smoothly to 0 at
     * {@link #RIGID_BLEND_BLOCKS} above it. Near the ring axis the warp of a
     * vehicle is a rotation about the axis a few blocks away, so a walker on its
     * deck saw the hull swing around instead of the deck passing underfoot;
     * with weight 0 the group is drawn at its plain offset from the camera,
     * matching the intrinsic coordinates collision uses.
     */
    public static double warpWeight(double anchorY, double worldTopY) {
        if (!Double.isFinite(anchorY) || !Double.isFinite(worldTopY)) return 1.0;
        double t = (anchorY - worldTopY) / RIGID_BLEND_BLOCKS;
        if (t <= 0.0) return 1.0;
        if (t >= 1.0) return 0.0;
        return 1.0 - t * t * (3.0 - 2.0 * t);
    }

    /**
     * Camera-relative offset of the entity from its anchor, in intrinsic axes, or
     * {@code null} when the anchor is unusable. The X part is taken across the
     * seam the short way.
     */
    @Nullable
    public static Vec3 entityOffset(RingGeometry geometry, Vec3 camera, Vec3 anchorPosition,
                                    double entityRelativeX, double entityRelativeY, double entityRelativeZ) {
        double dx = entityRelativeX - (anchorPosition.x - camera.x);
        double dy = entityRelativeY - (anchorPosition.y - camera.y);
        double dz = entityRelativeZ - (anchorPosition.z - camera.z);
        double circumference = geometry.circumferenceBlocks();
        dx -= circumference * Math.rint(dx / circumference);
        if (!Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)
                || Math.abs(dx) > MAX_ANCHOR_OFFSET || Math.abs(dy) > MAX_ANCHOR_OFFSET
                || Math.abs(dz) > MAX_ANCHOR_OFFSET) return null;
        return new Vec3(dx, dy, dz);
    }

    /** Warp of the anchor itself, using the same projection as unanchored entities. */
    public static RingObjectTransform anchorTransform(RingGeometry geometry, Vec3 camera, Vec3 anchorPosition) {
        return dev.ringworld.client.RingDistortionTuning.object(geometry, camera,
                anchorPosition.x - camera.x, anchorPosition.y - camera.y, anchorPosition.z - camera.z);
    }
}
