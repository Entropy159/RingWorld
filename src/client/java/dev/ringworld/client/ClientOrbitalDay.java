package dev.ringworld.client;

import dev.ringworld.world.RingOrbitalDay;

public class ClientOrbitalDay {
    /**
     * Width of the daylight ramp in {@link #altitudeDaylight}, as a share of the ring's diameter.
     */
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
     * @param radius       ring radius R
     * @param axisDistance distance of the point from the ring axis (clamped to [0, R])
     * @param edgeDistance distance along Z from the point to the band's +Z edge (clamped to >= 0)
     * @param localTicks   local time at the point's longitude (may be fractional)
     */
    public static double altitudeDaylight(double radius, double axisDistance, double edgeDistance, double localTicks) {
        var config = ClientRingState.config();
        if (config == null || !(radius > 0.0) || !Double.isFinite(axisDistance) || !Double.isFinite(edgeDistance) || !Double.isFinite(localTicks))
            return 0.0;
        double r = Math.max(0.0, Math.min(radius, axisDistance));
        double angle = 2.0 * Math.PI * (localTicks - 6000.0) / RingOrbitalDay.DAY_TICKS;
        double cos = Math.cos(angle), sin = Math.sin(angle);
        double chord = r * cos + Math.sqrt(Math.max(0.0, radius * radius - r * r * sin * sin));
        double diameter = 2.0 * radius;
        double threshold = Math.max(0.0, edgeDistance) / Math.tan(config.skySettings().sunAngleZ()) / diameter;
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
