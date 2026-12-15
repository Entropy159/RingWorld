package dev.ringworld.world;

import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;

/**
 * Chunk-free terrain/biome sampler shared by the creation preview and the
 * in-world pre-Atlas placeholder.
 */
public final class RingTerrainPreviewSampler {
    public static RingTerrainPreview generate(long worldHash, RingGeometry geometry, RingTerrainPreviewStage stage, ChunkGenerator generator, RandomState randomState, LevelHeightAccessor heightAccessor) {
        if (!(generator instanceof RingWorldGeneratorAccess access)) return null;
        var biomeSource = generator.getBiomeSource();
        var sampler = access.ringworld$getPeriodicClimateSampler(randomState);
        var resolver = biomeSource.createResolver(sampler);
        return RingPreviewColumns.during(geometry, stage, () -> RingTerrainPreviewGrid.generate(worldHash, geometry, stage, generator, randomState, heightAccessor, resolver::getNoiseBiome));
    }
}
