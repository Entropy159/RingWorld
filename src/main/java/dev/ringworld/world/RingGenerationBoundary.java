package dev.ringworld.world;

import dev.ringworld.config.WallSettings;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.function.IntFunction;

/**
 * Boundary operations performed during chunk generation, never live ticks.
 */
public final class RingGenerationBoundary {
    /**
     * Increment when rim placement/material semantics change.
     */
    public static final int RIM_STYLE_VERSION = 3;

    /**
     * Exclusive intrinsic Y immediately above the generated rim, clamped to
     * the owning world's vertical extent. Terrain above this bound remains
     * vanilla terrain; rim installation deliberately does not erase it.
     */
    public static int wallTopExclusive(int worldMinY, int worldHeight, int wallHeightBlocks) {
        if (worldHeight <= 0) throw new IllegalArgumentException("world height must be positive");
        if (wallHeightBlocks < 0) throw new IllegalArgumentException("wall height must be non-negative");
        long worldTopExclusive = (long) worldMinY + worldHeight;
        long requestedTopExclusive = (long) worldMinY + wallHeightBlocks;
        return (int) Math.min(requestedTopExclusive, worldTopExclusive);
    }

    public static boolean isExterior(ChunkAccess chunk, RingGeometry geometry) {
        return isExterior(chunk.getPos(), geometry);
    }

    public static boolean isExterior(ChunkPos pos, RingGeometry geometry) {
        return pos.getMaxBlockZ() < geometry.minWidthZ() || pos.getMinBlockZ() > geometry.maxWidthZ();
    }

    /**
     * Removes only cross-chunk feature spillover; noise generation is skipped entirely.
     */
    public static void clearExterior(ChunkAccess chunk) {
        ChunkPos pos = chunk.getPos();
        BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();
        LevelChunkSection[] sections = chunk.getSections();
        for (int sectionIndex = 0; sectionIndex < sections.length; sectionIndex++) {
            LevelChunkSection section = sections[sectionIndex];
            if (section.hasOnlyAir()) continue;
            int sectionBottomY = chunk.getMinY() + sectionIndex * 16;
            for (int localY = 0; localY < 16; localY++) {
                for (int localZ = 0; localZ < 16; localZ++) {
                    for (int localX = 0; localX < 16; localX++) {
                        if (section.getBlockState(localX, localY, localZ).isAir()) continue;
                        mutable.set(pos.getMinBlockX() + localX, sectionBottomY + localY, pos.getMinBlockZ() + localZ);
                        chunk.removeBlockEntity(mutable);
                        chunk.setBlockState(mutable, Blocks.AIR.defaultBlockState(), 0);
                    }
                }
            }
        }
    }

    /**
     * Installs the saved deterministic wall settings after features have finished.
     */
    public static void installRim(ChunkAccess chunk, RingGeometry geometry, int wallHeightBlocks, WallSettings style, long worldSeed) {
        if (wallHeightBlocks <= 0) return;
        ChunkPos pos = chunk.getPos();
        int firstZ = Math.max(pos.getMinBlockZ(), geometry.minWidthZ());
        int lastZ = Math.min(pos.getMaxBlockZ(), geometry.maxWidthZ());
        // Each rim covers a contiguous end of the band. Even the thickest
        // pair is separated by at least 64 blocks, wider than this chunk.
        while (firstZ <= lastZ && rimDepthAtZ(geometry, style, firstZ) < 0) firstZ++;
        if (firstZ > lastZ) return;
        while (rimDepthAtZ(geometry, style, lastZ) < 0) lastZ--;
        int top = wallTopExclusive(chunk.getMinY(), chunk.getHeight(), wallHeightBlocks);
        int circumference = geometry.circumferenceBlocks();
        BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();
        RimColumn[] columns = new RimColumn[lastZ - firstZ + 1];
        for (int x = pos.getMinBlockX(); x <= pos.getMaxBlockX(); x++) {
            for (int i = 0; i < columns.length; i++) {
                int depth = rimDepthAtZ(geometry, style, firstZ + i);
                columns[i] = rimColumn(style, x, depth, chunk.getMinY(), top, circumference, worldSeed);
            }
            // Keep the original write order, including air above broken bays.
            for (int y = chunk.getMinY(); y < top; y++) {
                for (int i = 0; i < columns.length; i++) {
                    mutable.set(x, y, firstZ + i);
                    chunk.removeBlockEntity(mutable);
                    chunk.setBlockState(mutable, columns[i].block(y), 0);
                }
            }
        }
    }

    record RimColumn(int topExclusive, IntFunction<BlockState> material) {
        BlockState block(int y) {
            return y < topExclusive ? material.apply(y) : Blocks.AIR.defaultBlockState();
        }
    }

    static RimColumn rimColumn(WallSettings style, int x, int depth, int bottom, int top,
                               int circumference, long seed) {
        int collapse = RingWallPattern.topCollapseDepth(style, x, depth, circumference, seed);
        return new RimColumn(top - collapse, y -> style.getFromRoll(RingWallPattern.materialRoll(style, x, y, bottom, depth, circumference, seed)));
    }

    /**
     * Replace only natural bedrock in the lowest layer; do not refill mined blocks.
     */
    public static void installUnderside(ChunkAccess chunk, RingGeometry geometry, WallSettings style, long seed) {
        var cp = chunk.getPos();
        int y = chunk.getMinY();
        var pos = new BlockPos.MutableBlockPos();
        int firstZ = Math.max(cp.getMinBlockZ(), geometry.minWidthZ());
        int lastZ = Math.min(cp.getMaxBlockZ(), geometry.maxWidthZ());
        for (int x = cp.getMinBlockX(); x <= cp.getMaxBlockX(); x++) {
            for (int z = firstZ; z <= lastZ; z++) {
                pos.set(x, y, z);
                if (!chunk.getBlockState(pos).is(Blocks.BEDROCK)) continue;
                // Fold the wall's vertical pattern across the underside from each rim.
                int patternY = y + Math.min(z - geometry.minWidthZ(), geometry.maxWidthZ() - z);
                chunk.setBlockState(pos, style.getFromRoll(RingWallPattern.materialRoll(style, x, patternY, chunk.getMinY(), 0, geometry.circumferenceBlocks(), seed)), 0);
            }
        }
    }

    /**
     * Returns inward rim depth for a band Z, or -1 when it is playable interior.
     */
    public static int rimDepthAtZ(RingGeometry geometry, WallSettings style, int z) {
        int lowDepth = z - geometry.minWidthZ();
        if (lowDepth >= 0 && lowDepth < style.thickness()) return lowDepth;
        int highDepth = geometry.maxWidthZ() - z;
        return highDepth >= 0 && highDepth < style.thickness() ? highDepth : -1;
    }
}
