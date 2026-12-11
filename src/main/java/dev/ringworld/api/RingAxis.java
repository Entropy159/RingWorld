package dev.ringworld.api;

import dev.ringworld.RingWorldMod;
import dev.ringworld.server.RingWorldServer;
import dev.ringworld.world.RingGeometry;
import dev.ringworld.world.RingPlayerMotion;
import dev.ringworld.world.RingVehicleMotion;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Axis geometry of the ring for mods that move things far above the surface.
 *
 * <p>Space is modelled as concentric cylinders around the ring axis, which sits
 * at intrinsic {@code axisY = 64 + R} with {@code R = C / 2π}. Motion along the
 * circumference at height {@code y} covers {@code R / (axisY - y)} times as much
 * intrinsic X as it does at the surface ({@link #motionScale}). Crossing the axis
 * puts an object on the opposite side of the ring ({@link #flip}).</p>
 *
 * <p>RingWorld applies this geometry to players itself: a free player's X
 * displacement is scaled by {@link #motionScale} on the client that simulates it
 * (the server widens its movement check to match), and the server flips a
 * riderless player that crosses the axis going up. A vehicle controlled by a
 * player (a ridden happy ghast) is treated the same way: its own X displacement
 * is scaled where it is simulated, the controlling client, and the server flips
 * it with its riders. Mods that move vehicles themselves should claim them with
 * {@link #registerMotionExemption}, together with everything their vehicles
 * carry, so the scale applies exactly once.</p>
 *
 * <p>Safe to call from server and client code. Off-ring levels report
 * {@code NaN} / {@code 1.0}. Registration hooks let other mods exempt entities
 * from motion scaling (anything that already moves with a vehicle) and anchor an
 * entity's ring warp to another entity when rendering (anything standing on or
 * riding a vehicle).</p>
 */
public final class RingAxis {
    /** Upper bound of {@link #motionScale}; caps the factor inside a cylinder of radius R / K_MAX. */
    public static final double K_MAX = 8.0;
    /**
     * {@link #flip} puts an entity at least this far below the axis on the far
     * side. Mirrored exactly, something that keeps climbing arrives just under
     * the axis and flips again within moments; the gap gives it a clear climb first.
     */
    public static final double FLIP_LANDING_GAP = 16.0;

    private static final List<Predicate<Entity>> MOTION_EXEMPTIONS = new CopyOnWriteArrayList<>();
    private static final List<Function<Entity, Entity>> RENDER_ANCHORS = new CopyOnWriteArrayList<>();
    private static final AtomicBoolean EXEMPTION_FAILURE_LOGGED = new AtomicBoolean();
    private static final AtomicBoolean ANCHOR_FAILURE_LOGGED = new AtomicBoolean();
    private static final AtomicBoolean LOOKUP_FAILURE_LOGGED = new AtomicBoolean();
    @Nullable private static volatile Function<Level, RingGeometry> clientGeometry;

    private RingAxis() { }

    // ---------------------------------------------------------------- geometry

    /** Intrinsic Y of the ring axis for {@code level}, or {@code NaN} when it is not a ring. */
    public static double axisY(Level level) {
        RingGeometry geometry = geometry(level);
        return geometry == null ? Double.NaN : geometry.physicalCenterY();
    }

    /**
     * Factor applied to the X (circumference) part of free motion at height {@code y}:
     * {@code clamp(R / (axisY - y), 1, K_MAX)}. {@code 1.0} off-ring; {@code K_MAX}
     * at or past the axis.
     */
    public static double motionScale(Level level, double y) {
        RingGeometry geometry = geometry(level);
        if (geometry == null) return 1.0;
        return motionScale(geometry.radius(), geometry.physicalCenterY(), y);
    }

    /** Pure form of {@link #motionScale(Level, double)}. */
    public static double motionScale(double radius, double axisY, double y) {
        if (!Double.isFinite(radius) || !Double.isFinite(axisY) || !Double.isFinite(y)) return 1.0;
        double distance = axisY - y;
        if (distance <= 0.0) return K_MAX;
        double k = radius / distance;
        return k < 1.0 ? 1.0 : Math.min(k, K_MAX);
    }

    // -------------------------------------------------------------------- flip

    /** Result of {@link #flipped}: the pose on the far side of the axis. */
    public record FlipPose(double x, double y, double z,
                           double vx, double vy, double vz,
                           float yaw, float pitch) { }

    /**
     * Pure flip transform: the 180° turn about the ring axis with the body put
     * upright on the far side. {@code x' = wrap(x + C/2)} into {@code [0, C)},
     * {@code y' = 2·axisY - y}, {@code z' = z}; vx and vy negated; yaw and pitch negated.
     */
    public static FlipPose flipped(int circumferenceBlocks, double axisY,
                                   double x, double y, double z,
                                   double vx, double vy, double vz,
                                   float yaw, float pitch) {
        if (circumferenceBlocks <= 0) throw new IllegalArgumentException("circumference must be positive");
        double wrapped = (x + circumferenceBlocks / 2.0) % circumferenceBlocks;
        if (wrapped < 0.0) wrapped += circumferenceBlocks;
        if (wrapped >= circumferenceBlocks) wrapped -= circumferenceBlocks;
        return new FlipPose(wrapped, 2.0 * axisY - y, z, -vx, -vy, vz, -yaw, -pitch);
    }

    /**
     * Moves {@code entity} to the opposite side of the ring axis (see {@link #flipped}),
     * arriving at least {@link #FLIP_LANDING_GAP} below the axis.
     * Server-side only; returns {@code false} and does nothing on a client level or
     * off-ring. Players are teleported with absolute position, velocity and view;
     * a vehicle is teleported together with its passengers (see below); other
     * entities are moved in place with their previous position snapped so they do
     * not interpolate across the ring.
     *
     * <p>A server player's own velocity is not simulated on the server, so for a
     * {@link ServerPlayer} the velocity is taken from its last client-reported move,
     * with the X part divided by the motion scale it was moved with. RingWorld flips
     * free players itself when they cross the axis going up, and player-ridden
     * vehicles (the root vehicle, controlled by a player) as well; other callers
     * handle their own vehicles.</p>
     *
     * <p>A vehicle (an entity with passengers) is flipped with everything riding
     * it: the passengers stay mounted, and every rider's view becomes the flip of
     * its own look ({@code yaw' = -yaw}, {@code pitch' = -pitch}). A vehicle
     * controlled by a player's client receives its new pose through vanilla's
     * vehicle teleport, which the client applies without interpolation. Flip the
     * root vehicle only, never a passenger.</p>
     */
    @ApiStatus.Experimental
    public static boolean flip(Entity entity) {
        if (!(entity.level() instanceof ServerLevel level)) return false;
        return flip(entity, currentVelocity(entity, level));
    }

    /**
     * {@link #flip(Entity)} with an explicit velocity before the flip (physical
     * units; it is turned with the pose). Server-side only.
     */
    @ApiStatus.Experimental
    public static boolean flip(Entity entity, Vec3 velocity) {
        if (!(entity.level() instanceof ServerLevel level)) return false;
        RingGeometry geometry = geometry(level);
        if (geometry == null) return false;
        FlipPose pose = flipped(geometry.circumferenceBlocks(), geometry.physicalCenterY(),
                entity.getX(), entity.getY(), entity.getZ(),
                velocity.x, velocity.y, velocity.z,
                entity.getYRot(), entity.getXRot());
        Vec3 position = new Vec3(pose.x(),
                Math.min(pose.y(), geometry.physicalCenterY() - FLIP_LANDING_GAP), pose.z());
        Vec3 turnedVelocity = new Vec3(pose.vx(), pose.vy(), pose.vz());
        if (entity instanceof ServerPlayer player) {
            // Same-level teleport: no vehicle (asPassenger is false, and callers
            // flip only riderless players), the fall-flying flag is untouched, and
            // the client applies the packet without interpolation.
            player.teleport(new TeleportTransition(level, position, turnedVelocity,
                    pose.yaw(), pose.pitch(), Set.of(), TeleportTransition.DO_NOTHING));
            return true;
        }
        if (entity.isVehicle()) {
            flipVehicle(entity, level, position, turnedVelocity, pose);
            return true;
        }
        entity.setPos(position);
        entity.setDeltaMovement(turnedVelocity);
        entity.setYRot(pose.yaw());
        entity.setXRot(pose.pitch());
        entity.setYHeadRot(pose.yaw());
        if (entity instanceof LivingEntity living) living.setYBodyRot(pose.yaw());
        entity.setOldPosAndRot();
        entity.needsSync = true;
        return true;
    }

    /**
     * Flips a vehicle together with everything riding it, through vanilla's
     * same-level teleport of an entity with passengers (as {@code /tp} does for a
     * ridden entity). Passengers are teleported as passengers and stay mounted. A
     * player passenger gets a position packet whose acknowledgement the server
     * waits for, so vehicle moves the controlling client sent before the flip are
     * dropped. The controlling client receives the vehicle's new position,
     * rotation and velocity in an entity teleport packet and applies them without
     * interpolation, because the jump is far longer than 64 blocks. Vanilla turns
     * passengers by the vehicle's yaw delta; afterwards every rider's view is set
     * to the flip of its own look, players through a rotation packet (a passenger
     * client ignores the rotation of a position packet).
     */
    private static void flipVehicle(Entity vehicle, ServerLevel level, Vec3 position,
                                    Vec3 turnedVelocity, FlipPose pose) {
        List<Entity> riders = new ArrayList<>();
        vehicle.getIndirectPassengers().forEach(riders::add);
        float[][] views = new float[riders.size()][];
        for (int i = 0; i < riders.size(); i++) {
            Entity rider = riders.get(i);
            views[i] = RingVehicleMotion.turnedView(rider.getYRot(), rider.getXRot());
        }
        // The far side may not be loaded yet; hold it until the riders' clients arrive.
        vehicle.placePortalTicket(BlockPos.containing(position));
        vehicle.teleport(new TeleportTransition(level, position, turnedVelocity,
                pose.yaw(), pose.pitch(), Set.of(), TeleportTransition.DO_NOTHING));
        for (int i = 0; i < riders.size(); i++) {
            Entity rider = riders.get(i);
            if (rider.isRemoved() || rider.getRootVehicle() != vehicle) continue;
            // ServerPlayer.forceSetRotation also sends the rotation packet.
            rider.forceSetRotation(views[i][0], false, views[i][1], false);
            if (rider instanceof LivingEntity living) living.setYBodyRot(views[i][0]);
        }
    }

    private static Vec3 currentVelocity(Entity entity, ServerLevel level) {
        if (!(entity instanceof ServerPlayer player)) return entity.getDeltaMovement();
        Vec3 moved = player.getKnownMovement();
        if (!RingPlayerMotion.mayScale(player)) return moved;
        double k = motionScale(level, player.getY() - moved.y);
        return new Vec3(RingPlayerMotion.physicalX(moved.x, k), moved.y, moved.z);
    }

    // ------------------------------------------------------------ registration

    /**
     * Registers a predicate that exempts entities from motion scaling. Use it for
     * anything whose motion is already carried by a vehicle (passengers, walkers on
     * a moving deck, towed entities), so the scale applies exactly once.
     */
    public static void registerMotionExemption(Predicate<Entity> exemption) {
        if (exemption == null) throw new IllegalArgumentException("exemption is required");
        MOTION_EXEMPTIONS.add(exemption);
    }

    /** True when any registered exemption claims {@code entity}. A failing callback counts as "no". */
    public static boolean isMotionExempt(Entity entity) {
        if (entity == null) return false;
        for (Predicate<Entity> exemption : MOTION_EXEMPTIONS) {
            try {
                if (exemption.test(entity)) return true;
            } catch (Throwable failure) {
                logOnce(EXEMPTION_FAILURE_LOGGED, "motion exemption", failure);
            }
        }
        return false;
    }

    /**
     * Registers a render anchor. For an entity standing on or riding a vehicle,
     * return the vehicle; the client then warps the entity rigidly with the
     * anchor instead of warping its own position. Return {@code null} otherwise.
     */
    public static void registerRenderAnchor(Function<Entity, Entity> anchor) {
        if (anchor == null) throw new IllegalArgumentException("anchor is required");
        RENDER_ANCHORS.add(anchor);
    }

    /** First non-null, non-self anchor from the registered callbacks, or {@code null}. */
    @Nullable
    public static Entity renderAnchor(Entity entity) {
        if (entity == null) return null;
        for (Function<Entity, Entity> anchor : RENDER_ANCHORS) {
            try {
                Entity result = anchor.apply(entity);
                if (result != null && result != entity) return result;
            } catch (Throwable failure) {
                logOnce(ANCHOR_FAILURE_LOGGED, "render anchor", failure);
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- internal

    /** Installed by RingWorld's client bootstrap; maps client levels to their geometry. */
    @ApiStatus.Internal
    public static void installClientGeometry(Function<Level, RingGeometry> lookup) {
        clientGeometry = lookup;
    }

    @Nullable
    private static RingGeometry geometry(Level level) {
        if (level == null) return null;
        try {
            if (level instanceof ServerLevel serverLevel) {
                return RingWorldServer.isOverworld(serverLevel)
                        ? RingWorldServer.geometryFor(serverLevel) : null;
            }
            Function<Level, RingGeometry> lookup = clientGeometry;
            return lookup == null ? null : lookup.apply(level);
        } catch (RuntimeException failure) {
            logOnce(LOOKUP_FAILURE_LOGGED, "geometry lookup", failure);
            return null;
        }
    }

    private static void logOnce(AtomicBoolean latch, String what, Throwable failure) {
        if (latch.compareAndSet(false, true)) {
            RingWorldMod.LOGGER.error("RingAxis {} callback failed; further failures are ignored silently", what, failure);
        }
    }
}
