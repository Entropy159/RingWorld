package dev.ringworld.world;

import dev.ringworld.api.RingAxis;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/**
 * Player side of the ring axis geometry ({@link RingAxis}): which player moves
 * are scaled along the circumference, the matching anti-cheat allowance, and
 * when a player crosses the axis.
 *
 * <p>Only the X part of a free player's per-tick displacement is scaled; the
 * velocity stays physical, so drag, glide and fall damage are unchanged. A move
 * is free when the player rides nothing, starts the move airborne, is not
 * creative-flying or spectating, and no registered exemption claims it
 * ({@link RingAxis#isMotionExempt}). Creative flight is excluded on purpose:
 * it is a building and inspection tool, where a tap that moves eight blocks
 * instead of one makes precise placement high up impractical, and the plan's
 * target is elytra flight and falling.</p>
 *
 * <p>The pure helpers take plain numbers so they can be unit-tested; the
 * {@link Player} overloads read the live state.</p>
 */
public final class RingPlayerMotion {
    /** Server packet-handler ticks during which a player cannot be flipped again. */
    public static final int FLIP_COOLDOWN_TICKS = 10;

    private RingPlayerMotion() { }

    // ------------------------------------------------------------ pure helpers

    /**
     * True when a player in this state may have its moves scaled at all,
     * ignoring whether it is on the ground. Used where the start-of-move
     * ground state is not known (the server's anti-cheat allowance): on the
     * ground k is close to 1, so the wider allowance costs nothing there.
     */
    public static boolean mayScale(boolean riding, boolean creativeFlying, boolean spectator) {
        return !riding && !creativeFlying && !spectator;
    }

    /** True when this move is scaled: {@link #mayScale} and airborne at the start of the move. */
    public static boolean scalesMove(boolean riding, boolean onGroundAtStart,
                                     boolean creativeFlying, boolean spectator) {
        return mayScale(riding, creativeFlying, spectator) && !onGroundAtStart;
    }

    /**
     * Vanilla's "moved too quickly" test is {@code moved² - expected² > slack},
     * with {@code moved² = dx² + dy² + dz²} measured from positions and
     * {@code expected² = |velocity|²}. A scaled move covers {@code dx = k·vx},
     * so measuring X in physical units ({@code dx / k}) restores vanilla's
     * test exactly. Returned is the expected term that does this when vanilla
     * subtracts it from its own {@code moved²}: the X part of the allowance
     * widens by k², Y and Z stay as strict as vanilla.
     */
    public static double antiCheatExpectedSqr(double expectedSqr, double xDistance, double k) {
        if (!(k > 1.0) || !Double.isFinite(k) || !Double.isFinite(xDistance)) return expectedSqr;
        return expectedSqr + xDistance * xDistance * (1.0 - 1.0 / (k * k));
    }

    /** Physical X velocity behind a scaled X displacement. */
    public static double physicalX(double displacementX, double k) {
        return k > 1.0 && Double.isFinite(k) ? displacementX / k : displacementX;
    }

    /** True when a move from {@code previousY} to {@code y} crosses the axis going up. */
    public static boolean crossesAxisUpward(double previousY, double y, double axisY) {
        if (!Double.isFinite(previousY) || !Double.isFinite(y) || !Double.isFinite(axisY)) return false;
        return previousY < axisY && y >= axisY;
    }

    /**
     * True when a move from {@code previousY} to {@code y} goes up and ends at or
     * past the axis. Wider than {@link #crossesAxisUpward}: it also holds for a
     * climb that crossed while a flip was on cooldown, so nothing keeps rising
     * above the axis unflipped.
     */
    public static boolean climbsAtOrPastAxis(double previousY, double y, double axisY) {
        if (!Double.isFinite(previousY) || !Double.isFinite(y) || !Double.isFinite(axisY)) return false;
        return y >= axisY && y > previousY;
    }

    /** True when at least {@code cooldown} ticks passed since the last flip. */
    public static boolean flipCooldownElapsed(long now, long lastFlip, int cooldown) {
        return now - lastFlip >= cooldown;
    }

    // ------------------------------------------------------------- live state

    /** {@link #mayScale} for a live player, including the exemption callbacks. */
    public static boolean mayScale(Player player) {
        return mayScale(player.isPassenger(), player.getAbilities().flying, player.isSpectator())
                && !RingAxis.isMotionExempt(player);
    }

    /**
     * Scales the X part of a player's own move ({@code MoverType.SELF}) by
     * {@link RingAxis#motionScale}. Returns {@code delta} unchanged off-ring,
     * near the surface where k is 1, and for any move that is not free.
     */
    public static Vec3 scaleSelfMove(Player player, Vec3 delta) {
        if (delta.x == 0.0) return delta;
        if (!scalesMove(player.isPassenger(), player.onGround(),
                player.getAbilities().flying, player.isSpectator())) return delta;
        double k = RingAxis.motionScale(player.level(), player.getY());
        if (!(k > 1.0)) return delta;
        // Exemption callbacks belong to other mods; ask them last.
        if (RingAxis.isMotionExempt(player)) return delta;
        return new Vec3(delta.x * k, delta.y, delta.z);
    }
}
