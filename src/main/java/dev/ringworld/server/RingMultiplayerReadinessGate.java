package dev.ringworld.server;

/**
 * Pure pacing barrier for the disposable two-client seam fixture.
 *
 * <p>The seam assertion and the post-portal weather assertion sample real
 * client interpolation. Starting either during a cold server hitch turns an
 * infrastructure delay into a false topology failure, so callers first
 * observe a bounded run of normally paced server ticks.</p>
 */
public final class RingMultiplayerReadinessGate {
    public static final int REQUIRED_CONSECUTIVE_ON_TIME_TICKS = 100;
    public static final int MAXIMUM_OBSERVED_TICKS = 1200;
    public static final long MAXIMUM_TICK_INTERVAL_NANOS = 100000000L;
    public static final long MAXIMUM_WAIT_NANOS = 60000000000L;

    public enum Result {
        WARMING, READY, TIMED_OUT
    }

    private long startedNanos = Long.MIN_VALUE;
    private long previousTickNanos = Long.MIN_VALUE;
    private int observedTicks;
    private int consecutiveOnTimeTicks;
    private long longestTickIntervalNanos;

    public Result observe(long nowNanos) {
        if (startedNanos == Long.MIN_VALUE) {
            startedNanos = nowNanos;
            previousTickNanos = nowNanos;
            observedTicks = 1;
            consecutiveOnTimeTicks = 0;
            return Result.WARMING;
        }

        long intervalNanos = Math.max(0L, nowNanos - previousTickNanos);
        previousTickNanos = nowNanos;
        longestTickIntervalNanos = Math.max(longestTickIntervalNanos, intervalNanos);
        observedTicks++;
        if (intervalNanos <= MAXIMUM_TICK_INTERVAL_NANOS) {
            consecutiveOnTimeTicks++;
            if (consecutiveOnTimeTicks >= REQUIRED_CONSECUTIVE_ON_TIME_TICKS) {
                return Result.READY;
            }
        } else {
            consecutiveOnTimeTicks = 0;
        }

        if (observedTicks >= MAXIMUM_OBSERVED_TICKS || nowNanos - startedNanos >= MAXIMUM_WAIT_NANOS) {
            return Result.TIMED_OUT;
        }
        return Result.WARMING;
    }

    public int observedTicks() {
        return observedTicks;
    }

    public int consecutiveOnTimeTicks() {
        return consecutiveOnTimeTicks;
    }

    public long longestTickIntervalNanos() {
        return longestTickIntervalNanos;
    }
}
