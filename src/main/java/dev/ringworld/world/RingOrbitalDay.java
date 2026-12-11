package dev.ringworld.world;

/**
 * Orbital day cycle maths (experiment branch, 2026-11-22). Pure and loader-neutral.
 *
 * <p>Model: the star is far away in a fixed direction {@link #TILT_DEGREES} out of the ring's
 * plane, and the ring spins once per Minecraft day. A point on the inner surface is in day
 * when that surface faces the star, so half the ring is lit and the terminator sweeps around
 * at {@code circumference / 24000} blocks per tick.
 *
 * <p>Everything reduces to one rule: the local time at intrinsic X is the world clock minus
 * the longitude's share of a day,
 * <pre>    local = world - (wrapX(x) / C) * 24000</pre>
 * With that, vanilla's own sky conventions are physically right on the ring: the sun and
 * stars rotate about world Z (vanilla's sky axis, which is the ring's axis here), the sun
 * rises toward +X, and with the 15 degree tilt applied toward +Z its local elevation is
 * {@code asin(cos(tilt) * cos(2 pi (local - 6000) / 24000))}, which is exactly the elevation of
 * the fixed physical star seen from that point of the spinning ring (see RingOrbitalDayTest).
 *
 * <p>Why 15 degrees: edge-on, the far side of the ring would eclipse the star at every noon;
 * the band only spans about +/-1.5 degrees seen from across the ring, so any tilt clears it.
 * Near the horizon the star is hidden by the floor curving up and by the rim on its side, at
 * about 9 degrees elevation mid-band with 15 degrees of tilt versus 10.5 with 10. Noon height
 * is 90 - tilt.
 */
public final class RingOrbitalDay {
    public static final double TILT_DEGREES = 15.0;
    public static final double TILT_RADIANS = Math.toRadians(TILT_DEGREES);
    public static final long DAY_TICKS = 24_000L;

    private RingOrbitalDay() { }

    /** Ticks to subtract from the world clock at this longitude, in [0, DAY_TICKS). */
    public static long longitudeOffsetTicks(RingGeometry geometry, double blockX) {
        long offset = Math.round(geometry.wrapX(blockX) / geometry.circumferenceBlocks() * DAY_TICKS);
        return Math.floorMod(offset, DAY_TICKS);
    }

    /** Local clock at this longitude; never negative, so day counts stay sane in a new world. */
    public static long localTicks(RingGeometry geometry, long worldTicks, double blockX) {
        long local = worldTicks - longitudeOffsetTicks(geometry, blockX);
        return local >= 0 ? local : local + DAY_TICKS;
    }

    /** Sine of the star's elevation at this longitude for the given world time (ticks may be fractional). */
    public static double sunElevationSine(RingGeometry geometry, double worldTicks, double blockX) {
        double local = worldTicks - (double)longitudeOffsetTicks(geometry, blockX);
        return Math.cos(TILT_RADIANS) * Math.cos(2.0 * Math.PI * (local - 6000.0) / DAY_TICKS);
    }

    /** Width of the daylight ramp in {@link #altitudeDaylight}, as a share of the ring's diameter. */
    private static final double DAYLIGHT_RAMP = 0.25;

    /**
     * Extra daylight high above the surface, in [0, 1]: 0 leaves the local sky
     * brightness as it is, 1 means full day whatever the local time.
     *
     * <p>Seen from inside the ring the star is hidden only by the ring itself. Its
     * light travels a chord of length {@code L} (in the ring's plane) from the point to
     * the floor and escapes past the band's +Z edge when {@code L * tan(tilt)} exceeds
     * the distance to that edge. On the surface {@code L = 2R * cos(hourAngle)} by
     * day and 0 by night; at distance {@code r} from the axis it is
     * {@code r * cos(a) + sqrt(R^2 - r^2 sin^2(a))}, which never drops below
     * {@code R - r}. So night shortens with height and, once {@code R - r} clears the
     * band edge (about 950 blocks up mid-band on a 512 wide ring), ends: the star
     * shines past the rim from below. The result is the daylight a surface point with
     * the same chord would have, minus what this longitude's surface has now, so it is
     * exactly 0 on the surface. Rim walls are ignored.
     *
     * @param radius         ring radius R
     * @param axisDistance   distance of the point from the ring axis (clamped to [0, R])
     * @param edgeDistance   distance along Z from the point to the band's +Z edge (clamped to >= 0)
     * @param localTicks     local time at the point's longitude (may be fractional)
     */
    public static double altitudeDaylight(double radius, double axisDistance, double edgeDistance,
                                          double localTicks) {
        if (!(radius > 0.0) || !Double.isFinite(axisDistance) || !Double.isFinite(edgeDistance)
                || !Double.isFinite(localTicks)) return 0.0;
        double r = Math.max(0.0, Math.min(radius, axisDistance));
        double angle = 2.0 * Math.PI * (localTicks - 6000.0) / DAY_TICKS;
        double cos = Math.cos(angle), sin = Math.sin(angle);
        double chord = r * cos + Math.sqrt(Math.max(0.0, radius * radius - r * r * sin * sin));
        double diameter = 2.0 * radius;
        double threshold = Math.max(0.0, edgeDistance) / Math.tan(TILT_RADIANS) / diameter;
        double here = daylightRamp(chord / diameter, threshold);
        double surface = daylightRamp(Math.max(0.0, cos), threshold);
        return Math.max(0.0, Math.min(1.0, here - surface));
    }

    private static double daylightRamp(double chordShare, double threshold) {
        double t = (chordShare - threshold) / DAYLIGHT_RAMP;
        if (t <= 0.0) return 0.0;
        if (t >= 1.0) return 1.0;
        return t * t * (3.0 - 2.0 * t);
    }
}
