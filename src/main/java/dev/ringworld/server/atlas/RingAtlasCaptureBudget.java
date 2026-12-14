package dev.ringworld.server.atlas;

/**
 * Shared player-load/ready-chunk capture ceiling; a single chunk is never split across ticks.
 */
public final class RingAtlasCaptureBudget {
    public static final int MAX_CHUNKS = 4;
    public static final long NANOS = 2000000;

    public static boolean allows(int captured, int requestLimit, long elapsedNanos) {
        return captured < Math.min(MAX_CHUNKS, requestLimit) && (captured == 0 || elapsedNanos < NANOS);
    }
}
