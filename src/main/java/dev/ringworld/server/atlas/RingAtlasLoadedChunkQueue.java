package dev.ringworld.server.atlas;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Coalesced owner-thread capture requests; retains coordinates, never live chunks.
 */
public final class RingAtlasLoadedChunkQueue {
    private final Set<Long> pending = new LinkedHashSet<>();

    public void enqueue(int x, int z) {
        pending.add(key(x, z));
    }

    public boolean contains(int x, int z) {
        return pending.contains(key(x, z));
    }

    public void remove(int x, int z) {
        pending.remove(key(x, z));
    }

    public int size() {
        return pending.size();
    }

    public Position poll() {
        var iterator = pending.iterator();
        if (!iterator.hasNext()) return null;
        long key = iterator.next();
        iterator.remove();
        return new Position((int) key, (int) (key >>> 32));
    }

    private static long key(int x, int z) {
        return (x & 0xffffffffL) | ((long) z << 32);
    }

    public record Position(int x, int z) {
    }
}
