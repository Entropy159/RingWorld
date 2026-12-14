package dev.ringworld.server.atlas;

import dev.ringworld.world.atlas.pregen.RingAtlasPregenerationCursor;
import dev.ringworld.world.RingGeometry;
import dev.ringworld.world.atlas.RingTerrainAtlas;

import java.util.Optional;

/**
 * Server-service scheduling seam kept free of Minecraft runtime types.
 *
 * <p>The cursor advances when a chunk is selected. This holder retains that
 * selection until the service confirms a full chunk was captured, preventing
 * a failed future from silently skipping canonical terrain.</p>
 */
public final class RingAtlasPregenerationSelection {
    private final RingAtlasPregenerationCursor cursor;
    private RingAtlasPregenerationCursor.Chunk selected;
    private long retryAfterTick;
    private int retryAttempt;

    public RingAtlasPregenerationSelection(RingGeometry geometry, RingTerrainAtlas atlas) {
        this(new RingAtlasPregenerationCursor(geometry, atlas));
    }

    public RingAtlasPregenerationSelection(RingAtlasPregenerationCursor cursor) {
        this.cursor = java.util.Objects.requireNonNull(cursor);
    }

    public long totalChunks() {
        return cursor.totalChunks();
    }

    public RingAtlasPregenerationCursor.Chunk selected() {
        return selected;
    }

    public boolean accepts(int chunkX, int chunkZ) {
        return selected != null && selected.chunkX() == chunkX && selected.chunkZ() == chunkZ;
    }

    public boolean mayRetryAt(long tick) {
        return tick >= retryAfterTick;
    }

    public Optional<RingAtlasPregenerationCursor.Chunk> select() {
        if (selected == null) selected = cursor.nextChunk().orElse(null);
        return Optional.ofNullable(selected);
    }

    public void captured() {
        if (selected == null) throw new IllegalStateException("no selected chunk was captured");
        selected = null;
        retryAttempt = 0;
        retryAfterTick = 0L;
    }

    /**
     * @return false after the bounded retry policy is exhausted.
     */
    public boolean failed(long tick, int maxRetries) {
        if (selected == null) throw new IllegalStateException("no selected chunk failed");
        retryAttempt++;
        if (retryAttempt > maxRetries) return false;
        retryAfterTick = tick + 20L * retryAttempt;
        return true;
    }

    public int retryAttempt() {
        return retryAttempt;
    }
}
