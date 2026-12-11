package dev.ringworld.world;

import dev.ringworld.api.RingAxis;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/**
 * Player-ridden vehicles on the ring axis geometry ({@link RingAxis}): the
 * vehicle counterpart of {@link RingPlayerMotion}.
 *
 * <p>A vehicle whose controlling passenger is a player is simulated by that
 * player's client: on the server {@code Entity.isClientAuthoritative()} is true,
 * so {@code LivingEntity.travelRidden} zeroes the server's velocity and skips
 * the move, and the client sends each result in a
 * {@code ServerboundMoveVehiclePacket} that the server replays with
 * {@code MoverType.PLAYER}. The X part of the vehicle's own move
 * ({@code MoverType.SELF}) is therefore scaled only where the move is
 * simulated (the instance with local authority), so the scale applies exactly
 * once; the server widens its vehicle speed check to match and flips the
 * vehicle, with its riders, when it crosses the axis going up.</p>
 *
 * <p>A move is scaled when the vehicle is controlled by a player, is a root
 * vehicle (not itself carried), starts the move airborne, and no registered
 * exemption claims it. Riders are never scaled: they ride
 * ({@link RingPlayerMotion} skips passengers), and their position follows the
 * vehicle.</p>
 */
public final class RingVehicleMotion {
    private RingVehicleMotion() { }

    // ------------------------------------------------------------ pure helpers

    /**
     * True when a vehicle in this state may have its moves scaled at all,
     * ignoring the ground and the side. Used by the server's speed check.
     */
    public static boolean mayScale(boolean playerControlled, boolean passenger) {
        return playerControlled && !passenger;
    }

    /**
     * True when this vehicle move is scaled: {@link #mayScale}, simulated on this
     * instance (local authority), and airborne at the start of the move.
     */
    public static boolean scalesMove(boolean playerControlled, boolean passenger,
                                     boolean localAuthority, boolean onGroundAtStart) {
        return mayScale(playerControlled, passenger) && localAuthority && !onGroundAtStart;
    }

    /**
     * View of a rider after the flip: the same turn as the flip itself
     * ({@code yaw' = -yaw}, {@code pitch' = -pitch}), so every look direction
     * {@code (dx, dy, dz)} becomes {@code (-dx, -dy, dz)}, the image under the
     * 180 degree turn about the ring axis.
     */
    public static float[] turnedView(float yaw, float pitch) {
        return new float[] {-yaw, -pitch};
    }

    // ------------------------------------------------------------- live state

    /** True when {@code vehicle} is controlled by a player (the vehicle's own test). */
    public static boolean isPlayerControlled(Entity vehicle) {
        return vehicle.isVehicle() && vehicle.getControllingPassenger() instanceof Player;
    }

    /** {@link #mayScale} for a live vehicle, including the exemption callbacks. */
    public static boolean mayScale(Entity vehicle) {
        return mayScale(isPlayerControlled(vehicle), vehicle.isPassenger())
                && !RingAxis.isMotionExempt(vehicle);
    }

    /**
     * Scales the X part of a player-ridden vehicle's own move
     * ({@code MoverType.SELF}) by {@link RingAxis#motionScale}. Returns
     * {@code delta} unchanged for anything else: riderless or mob-ridden
     * entities, instances that only replay the move, off-ring, and near the
     * surface where k is 1.
     */
    public static Vec3 scaleSelfMove(Entity vehicle, Vec3 delta) {
        if (delta.x == 0.0 || !vehicle.isVehicle()) return delta;
        if (!scalesMove(isPlayerControlled(vehicle), vehicle.isPassenger(),
                vehicle.isLocalInstanceAuthoritative(), vehicle.onGround())) return delta;
        double k = RingAxis.motionScale(vehicle.level(), vehicle.getY());
        if (!(k > 1.0)) return delta;
        // Exemption callbacks belong to other mods; ask them last.
        if (RingAxis.isMotionExempt(vehicle)) return delta;
        return new Vec3(delta.x * k, delta.y, delta.z);
    }
}
