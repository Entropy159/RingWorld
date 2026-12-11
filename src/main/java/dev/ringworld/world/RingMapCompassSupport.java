package dev.ringworld.world;

/**
 * Loader-neutral nearest-image rules for vanilla maps and compass needles.
 *
 * <p>Map pixels and decorations are relative to a saved map centre, while a
 * compass target is relative to its holder. Neither relationship may use a
 * flat X subtraction across the RingWorld seam.</p>
 */
public final class RingMapCompassSupport {
    /**
     * Computes the decoration delta from its map centre through the nearest image.
     */
    public static float nearestMapDecorationDeltaX(RingGeometry geometry, int mapCenterX, int scale, double canonicalX) {
        return (float) ((geometry.nearestImageX(canonicalX, mapCenterX) - mapCenterX) / scale);
    }

    /**
     * Mirrors vanilla's exact-target rejection using shortest periodic X distance.
     */
    public static boolean isCompassTargetDistinct(RingGeometry geometry, double targetX, double targetY, double targetZ, double holderX, double holderY, double holderZ) {
        double dx = geometry.shortestCircumferenceDelta(holderX, targetX);
        double dy = targetY - holderY;
        double dz = targetZ - holderZ;
        return dx * dx + dy * dy + dz * dz >= 1.0E-5F;
    }
}
