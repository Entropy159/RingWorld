package dev.ringworld.mixin;

import dev.ringworld.config.WallSettings;
import dev.ringworld.world.RingGeometry;
import dev.ringworld.world.RingRandomStateAccess;
import dev.ringworld.world.RingWorldGeneratorAccess;
import dev.ringworld.world.wall.RingGenerationBoundary;
import net.minecraft.core.Holder;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.CompletableFuture;

/**
 * Supplies a periodic density router only to the Overworld's registered generator.
 */
@Mixin(NoiseBasedChunkGenerator.class)
public abstract class NoiseChunkGeneratorMixin implements RingWorldGeneratorAccess {
    @Shadow
    @Final
    private Holder<NoiseGeneratorSettings> settings;
    @Unique
    private @Nullable RingGeometry geometry;
    @Unique
    private int wallHeight;
    @Unique
    private WallSettings wallStyle = WallSettings.DEFAULT;
    @Unique
    private long generatorSeed;

    @Override
    public void ringworld$setGeometry(RingGeometry geometry) {
        this.geometry = geometry;
    }

    @Override
    public @Nullable RingGeometry ringworld$getGeometry() {
        return geometry;
    }

    @Override
    public void ringworld$setWallHeight(int wallHeightBlocks) {
        wallHeight = wallHeightBlocks;
    }

    @Override
    public int ringworld$getWallHeight() {
        return wallHeight;
    }

    @Override
    public void ringworld$setWallStyle(WallSettings wallStyle) {
        this.wallStyle = wallStyle;
    }

    @Override
    public WallSettings ringworld$getWallStyle() {
        return wallStyle;
    }

    @Override
    public void ringworld$setGeneratorSeed(long generatorSeed) {
        this.generatorSeed = generatorSeed;
    }

    @Override
    public synchronized Climate.Sampler ringworld$getPeriodicClimateSampler(RandomState state) {
        if (geometry != null)
            ((RingRandomStateAccess) (Object) state).ringworld$configureNoise(geometry, generatorSeed, settings.value().seaLevel(), settings.value().noiseRouter());
        return state.createClimateSampler(SamplerContext.EMPTY_UNCACHED);
    }

    @Inject(method = "buildTerrain", at = @At("HEAD"), cancellable = true)
    private void skipExteriorTerrain(ChunkAccess chunk, Blender blender, RandomState state, StructureManager structures, BiomeManager biomes, WorldGenRegion region, java.util.Set<Holder<net.minecraft.world.level.biome.Biome>> possibleBiomes, CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (geometry != null && RingGenerationBoundary.isExterior(chunk, geometry))
            cir.setReturnValue(CompletableFuture.completedFuture(chunk));
    }

    @Redirect(method = "generateCarvers", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/WorldgenRandom;setLargeFeatureSeed(JII)V"))
    private void periodicCarverSeed(WorldgenRandom random, long seed, int x, int z) {
        random.setLargeFeatureSeed(seed, geometry == null ? x : geometry.wrapChunkX(x), z);
    }

    @ModifyVariable(method = "iterateNoiseColumn", at = @At("HEAD"), argsOnly = true, name = "blockX")
    private int canonicalizeHeightQueryX(int x) {
        return geometry == null ? x : geometry.wrapBlockX(x);
    }
}
