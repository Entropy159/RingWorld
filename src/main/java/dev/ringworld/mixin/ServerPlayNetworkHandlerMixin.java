package dev.ringworld.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.ringworld.api.RingAxis;
import dev.ringworld.world.RingGeometry;
import dev.ringworld.world.RingPlayerMotion;
import dev.ringworld.world.RingPlayerMovementAccess;
import dev.ringworld.world.RingVehicleMotion;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import dev.ringworld.server.RingWorldServer;
import dev.ringworld.server.RingWorldMultiplayerTest;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Accepts a client's continuous presentation coordinate while keeping the
 * authoritative server entity in the single canonical circumference plane.
 * The fold happens after vanilla validates the small local step and does not
 * send a corrective teleport back to the client.
 *
 * <p>Ring axis geometry ({@link RingAxis}): the speed check measures the X part
 * of a free player's move in physical units, because the client scales it by
 * the motion scale, and a riderless player that crosses the axis going up is
 * flipped to the far side of the ring. A vehicle the player controls (a ridden
 * happy ghast) gets the same treatment in {@code handleMoveVehicle}: its client
 * scales the vehicle's X displacement, the speed check measures X in physical
 * units, and a root vehicle that crosses the axis going up is flipped with its
 * riders.</p>
 */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class ServerPlayNetworkHandlerMixin implements RingPlayerMovementAccess {
    @Shadow public ServerPlayer player;
    @Shadow private double firstGoodX;
    @Shadow private double lastGoodX;
    @Shadow private double vehicleFirstGoodX;
    @Shadow private double vehicleLastGoodX;
    @Shadow private double vehicleFirstGoodY;
    @Shadow private double vehicleFirstGoodZ;
    @Shadow private double vehicleLastGoodY;
    @Shadow private double vehicleLastGoodZ;
    @Shadow private int tickCount;

    @Unique private double ringworld$moveStartY = Double.NaN;
    @Unique private long ringworld$lastAxisFlipTick = Long.MIN_VALUE / 2;
    @Unique private double ringworld$vehicleMoveStartY = Double.NaN;

    @Override
    public void ringworld$resetPlayerMovementBaselines() {
        firstGoodX = player.getX();
        lastGoodX = player.getX();
    }

    // Both ordinary movement and teleport acknowledgements reach this method
    // in 26.3. Project before vanilla measures either against its baselines.
    @ModifyVariable(method = "handlePlayerPositionChange", at = @At("HEAD"),
            argsOnly = true, ordinal = 0)
    private double ringworld$projectPlayerMovement(double presentationX) {
        ServerLevel world = player.level();
        if (world.dimension() != Level.OVERWORLD) return presentationX;
        RingGeometry geometry = RingWorldServer.geometryFor(world);
        double nearestX = geometry.nearestImageX(presentationX, player.getX());
        RingWorldMultiplayerTest.recordPlayerMovementPacket(player, nearestX, geometry);
        double canonicalTargetX = geometry.wrapX(nearestX);

        // Server-owned pose changes such as entering a bed can choose the
        // adjacent canonical image without passing through this packet path.
        // Bring vanilla's anti-cheat baselines back to the image nearest the
        // authoritative pose before it computes a flat-space displacement.
        double alignedFirstGoodX = geometry.nearestImageX(firstGoodX, player.getX());
        double baselineShift = alignedFirstGoodX - firstGoodX;
        if (baselineShift != 0.0) {
            firstGoodX += baselineShift;
            lastGoodX += baselineShift;
        }

        // Validate a seam crossing entirely within the destination chart.
        // Letting vanilla move the bounding box from C-epsilon to C makes its
        // collision reconciliation inspect a box spanning two periodic block
        // charts, which can reject the otherwise ordinary final step. Shift
        // the source pose and anti-cheat baselines first, then give vanilla a
        // local epsilon-sized move ending directly in canonical storage.
        if (canonicalTargetX != nearestX) {
            double localSourceX = geometry.nearestImageX(player.getX(), canonicalTargetX);
            double sourceShift = localSourceX - player.getX();
            if (sourceShift != 0.0) {
                player.setPos(localSourceX, player.getY(), player.getZ());
                firstGoodX += sourceShift;
                lastGoodX += sourceShift;
                RingWorldServer.recordPlayerCanonicalWrap(player);
            }
        }

        return canonicalTargetX;
    }

    @Inject(method = "handlePlayerPositionChange", at = @At("HEAD"))
    private void ringworld$recordMoveStart(CallbackInfo ci) {
        ringworld$moveStartY = player.getY();
    }

    /**
     * Vanilla's "moved too quickly" test subtracts {@code |velocity|²} from the
     * squared distance since the last good position. The client moves a free
     * player {@code k} times further in X than its velocity, so the expected
     * term gains {@code dx²·(1 - 1/k²)}: the X part of the allowance widens by
     * k², Y and Z stay vanilla. The larger k of the start and the target
     * covers a packet that spans several ticks of climb or descent. The
     * "moved wrongly" test compares the server's replay of the client's own
     * displacement against the target, so it needs no change.
     */
    @ModifyExpressionValue(method = "handlePlayerPositionChange",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;lengthSqr()D", ordinal = 0))
    private double ringworld$widenRingMotionAllowance(double expectedSqr,
                                                       @Local(argsOnly = true, ordinal = 0) double targetX,
                                                       @Local(argsOnly = true, ordinal = 1) double targetY) {
        ServerLevel world = player.level();
        if (world.dimension() != Level.OVERWORLD) return expectedSqr;
        double k = Math.max(RingAxis.motionScale(world, player.getY()), RingAxis.motionScale(world, targetY));
        if (!(k > 1.0) || !RingPlayerMotion.mayScale(player)) return expectedSqr;
        // targetX was projected into the chart of firstGoodX at HEAD.
        return RingPlayerMotion.antiCheatExpectedSqr(expectedSqr, targetX - firstGoodX, k);
    }

    @Inject(method = "handlePlayerPositionChange", at = @At("TAIL"))
    private void ringworld$foldPlayerAfterMovement(CallbackInfo ci) {
        ServerLevel world = player.level();
        if (world.dimension() != Level.OVERWORLD) return;
        double shift = RingWorldServer.canonicalizeEntityPosition(player, RingWorldServer.geometryFor(world));
        if (shift == 0.0) return;
        RingWorldServer.recordPlayerCanonicalWrap(player);
        // Vanilla's anti-cheat baselines must move to the same coordinate
        // chart or the next perfectly ordinary packet looks C blocks long.
        firstGoodX += shift;
        lastGoodX += shift;
    }

    /**
     * Flips a riderless player that crossed the ring axis going up during an
     * accepted move. Runs after the fold, only for moves vanilla accepted (its
     * rejection paths return before TAIL). The flip is a same-level teleport:
     * fall-flying is a shared entity flag the teleport does not touch, the
     * client applies the position packet without interpolation (it snaps the
     * old position too), and the server ignores the client's pre-flip move
     * packets until the client acknowledges the teleport. The cooldown keeps a
     * player hovering at the axis from flipping on consecutive packets.
     */
    @Inject(method = "handlePlayerPositionChange", at = @At("TAIL"))
    private void ringworld$flipAcrossAxis(CallbackInfo ci) {
        double startY = ringworld$moveStartY;
        ringworld$moveStartY = Double.NaN;
        ServerLevel world = player.level();
        if (world.dimension() != Level.OVERWORLD || player.isPassenger() || player.isVehicle()
                || player.isSleeping() || player.isRemoved()) return;
        if (!RingPlayerMotion.climbsAtOrPastAxis(startY, player.getY(), RingAxis.axisY(world))) return;
        if (!RingPlayerMotion.flipCooldownElapsed(tickCount, ringworld$lastAxisFlipTick,
                RingPlayerMotion.FLIP_COOLDOWN_TICKS)) return;
        if (RingAxis.isMotionExempt(player)) return;
        Vec3 moved = player.getKnownMovement();
        double k = RingPlayerMotion.mayScale(player) ? RingAxis.motionScale(world, startY) : 1.0;
        Vec3 velocity = new Vec3(RingPlayerMotion.physicalX(moved.x, k), moved.y, moved.z);
        if (RingAxis.flip(player, velocity)) ringworld$lastAxisFlipTick = tickCount;
    }

    @ModifyVariable(method = "handleMoveVehicle", at = @At("HEAD"), argsOnly = true)
    private ServerboundMoveVehiclePacket ringworld$projectVehicleMovement(ServerboundMoveVehiclePacket packet) {
        ServerLevel world = player.level();
        Entity vehicle = player.getRootVehicle();
        if (world.dimension() != Level.OVERWORLD || vehicle == player) return packet;
        RingGeometry geometry = RingWorldServer.geometryFor(world);
        Vec3 position = packet.movingTo().position();
        double nearestX = geometry.nearestImageX(position.x, vehicle.getX());
        if (nearestX == position.x) return packet;
        return new ServerboundMoveVehiclePacket(
                net.minecraft.core.PositionAndRotation.of(new Vec3(nearestX, position.y, position.z),
                packet.movingTo().yRot(), packet.movingTo().xRot()), packet.onGround());
    }

    @Inject(method = "handleMoveVehicle", at = @At("TAIL"))
    private void ringworld$foldVehicleAfterMovement(ServerboundMoveVehiclePacket packet, CallbackInfo ci) {
        ServerLevel world = player.level();
        Entity vehicle = player.getRootVehicle();
        if (world.dimension() != Level.OVERWORLD || vehicle == player) return;
        RingGeometry geometry = RingWorldServer.geometryFor(world);
        double vehicleShift = RingWorldServer.canonicalizeEntityPosition(vehicle, geometry);
        if (vehicleShift != 0.0) {
            vehicleFirstGoodX += vehicleShift;
            vehicleLastGoodX += vehicleShift;
        }
        // Passenger poses were calculated before the vehicle folded.
        vehicle.getSelfAndPassengers().skip(1).forEach(passenger -> {
            double passengerShift = RingWorldServer.canonicalizeEntityPosition(passenger, geometry);
            if (passenger == player && passengerShift != 0.0) {
                firstGoodX += passengerShift;
                lastGoodX += passengerShift;
            }
        });
    }

    @Inject(method = "handleMoveVehicle", at = @At("HEAD"))
    private void ringworld$recordVehicleMoveStart(ServerboundMoveVehiclePacket packet, CallbackInfo ci) {
        Entity vehicle = player.getRootVehicle();
        ringworld$vehicleMoveStartY = vehicle == player ? Double.NaN : vehicle.getY();
    }

    /**
     * Vehicle counterpart of {@link #ringworld$widenRingMotionAllowance}: the
     * controlling client moves a player-ridden vehicle {@code k} times further
     * in X than its velocity, so the X part of vanilla's vehicle "moved too
     * quickly" allowance widens by k², Y and Z unchanged. The packet was
     * projected into the chart of {@code vehicleFirstGoodX} at HEAD.
     */
    @ModifyExpressionValue(method = "handleMoveVehicle",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;lengthSqr()D", ordinal = 0))
    private double ringworld$widenRingVehicleMotionAllowance(double expectedSqr,
                                                              @Local(argsOnly = true) ServerboundMoveVehiclePacket packet) {
        ServerLevel world = player.level();
        if (world.dimension() != Level.OVERWORLD) return expectedSqr;
        Entity vehicle = player.getRootVehicle();
        if (vehicle == player) return expectedSqr;
        Vec3 target = packet.movingTo().position();
        double k = Math.max(RingAxis.motionScale(world, vehicle.getY()), RingAxis.motionScale(world, target.y));
        if (!(k > 1.0) || !RingVehicleMotion.mayScale(vehicle)) return expectedSqr;
        return RingPlayerMotion.antiCheatExpectedSqr(expectedSqr, target.x - vehicleFirstGoodX, k);
    }

    /**
     * Flips a player-ridden root vehicle that crossed the ring axis going up
     * during an accepted move, together with its riders ({@code RingAxis.flip}
     * carries passengers through vanilla's vehicle teleport: they stay mounted,
     * the controlling client snaps the vehicle to its new pose without
     * interpolation, and the server drops the vehicle moves the client sent
     * before the flip until it acknowledges the passenger teleport). Runs after
     * the fold. A rejected move leaves the vehicle where it was, so it never
     * crosses. The cooldown is shared with the player flip.
     */
    @Inject(method = "handleMoveVehicle", at = @At("TAIL"))
    private void ringworld$flipVehicleAcrossAxis(ServerboundMoveVehiclePacket packet, CallbackInfo ci) {
        double startY = ringworld$vehicleMoveStartY;
        ringworld$vehicleMoveStartY = Double.NaN;
        ServerLevel world = player.level();
        if (world.dimension() != Level.OVERWORLD) return;
        Entity vehicle = player.getRootVehicle();
        if (vehicle == player || vehicle.isRemoved() || vehicle.getControllingPassenger() != player) return;
        if (!RingPlayerMotion.climbsAtOrPastAxis(startY, vehicle.getY(), RingAxis.axisY(world))) return;
        if (!RingPlayerMotion.flipCooldownElapsed(tickCount, ringworld$lastAxisFlipTick,
                RingPlayerMotion.FLIP_COOLDOWN_TICKS)) return;
        if (RingAxis.isMotionExempt(vehicle)) return;
        // The server does not simulate a client-controlled vehicle (its velocity
        // is zero here); take the velocity from the accepted displacement.
        Vec3 moved = player.getKnownMovement();
        double k = RingVehicleMotion.mayScale(vehicle) ? RingAxis.motionScale(world, startY) : 1.0;
        Vec3 velocity = new Vec3(RingPlayerMotion.physicalX(moved.x, k), moved.y, moved.z);
        if (RingAxis.flip(vehicle, velocity)) {
            ringworld$lastAxisFlipTick = tickCount;
            vehicleFirstGoodX = vehicleLastGoodX = vehicle.getX();
            vehicleFirstGoodY = vehicleLastGoodY = vehicle.getY();
            vehicleFirstGoodZ = vehicleLastGoodZ = vehicle.getZ();
        }
    }
}
