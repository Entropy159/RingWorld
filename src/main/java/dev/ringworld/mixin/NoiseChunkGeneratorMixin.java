package dev.ringworld.mixin;

import dev.ringworld.world.*;
import net.minecraft.core.Holder;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import org.apache.commons.lang3.mutable.MutableObject;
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

import java.util.Objects;
import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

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
    private int terrainNoiseMapping = RingTerrainNoiseMapping.CURRENT;
    @Unique
    private int wallHeight;
    @Unique
    private RingWallStyle wallStyle = RingWallStyle.LEGACY;
    @Unique
    private volatile boolean guaranteeStronghold;
    @Unique
    private RingWorldGenerationSettings generationSettings = RingWorldGenerationSettings.DEFAULT;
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
    public void ringworld$setTerrainNoiseMapping(int mappingVersion) {
        int supported = RingTerrainNoiseMapping.requireSupported(mappingVersion);
        if (terrainNoiseMapping == supported) return;
        terrainNoiseMapping = supported;
    }

    @Override
    public int ringworld$getTerrainNoiseMapping() {
        return terrainNoiseMapping;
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
    public void ringworld$setWallStyle(RingWallStyle wallStyle) {
        this.wallStyle = Objects.requireNonNull(wallStyle, "wallStyle");
    }

    @Override
    public RingWallStyle ringworld$getWallStyle() {
        return wallStyle;
    }

    @Override
    public void ringworld$setGuaranteeStronghold(boolean guaranteeStronghold) {
        this.guaranteeStronghold = guaranteeStronghold;
    }

    @Override
    public boolean ringworld$guaranteesStronghold() {
        return guaranteeStronghold;
    }

    @Override
    public void ringworld$setGenerationSettings(RingWorldGenerationSettings settings, long generatorSeed) {
        if (this.generationSettings.equals(settings) && this.generatorSeed == generatorSeed) return;
        this.generationSettings = Objects.requireNonNull(settings, "settings");
        this.generatorSeed = generatorSeed;
    }

    @Override
    public RingWorldGenerationSettings ringworld$getGenerationSettings() {
        return generationSettings;
    }

    @Override
    public synchronized Climate.Sampler ringworld$getPeriodicClimateSampler(RandomState state) {
        if (geometry != null)
            ((RingRandomStateAccess) (Object) state).ringworld$configureNoise(geometry, terrainNoiseMapping, generationSettings, generatorSeed, settings.value().seaLevel(), settings.value().noiseRouter());
        return state.createClimateSampler(SamplerContext.EMPTY_UNCACHED);
    }

    /**
     * Experiment 2026-11-22: build the river course before terrain fill.
     */
    @Inject(method = "buildTerrain", at = @At("HEAD"))
    private void ensureRiverCourseForTerrain(ChunkAccess chunk, Blender blender, RandomState state, StructureManager structures, BiomeManager biomes, WorldGenRegion region, java.util.Set<Holder<net.minecraft.world.level.biome.Biome>> possibleBiomes, CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        ringworld$riverTerrain(chunk, state);
    }

    @Inject(method = "buildTerrain", at = @At("HEAD"), cancellable = true)
    private void skipExteriorTerrain(ChunkAccess chunk, Blender blender, RandomState state, StructureManager structures, BiomeManager biomes, WorldGenRegion region, java.util.Set<Holder<net.minecraft.world.level.biome.Biome>> possibleBiomes, CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (geometry != null && RingGenerationBoundary.isExterior(chunk, geometry))
            cir.setReturnValue(CompletableFuture.completedFuture(chunk));
    }

    @Redirect(method = "generateCarvers", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/WorldgenRandom;setLargeFeatureSeed(JII)V"))
    private void periodicCarverSeed(WorldgenRandom random, long seed, int x, int z) {
        random.setLargeFeatureSeed(seed, geometry == null ? x : RingTerrainNoiseMapping.carverSeedChunkX(geometry, terrainNoiseMapping, x), z);
    }

    /**
     * Experiment 2026-11-22: carvers are the last step of 26.3's combined buildTerrain,
     * so this sees the final channel; see {@link dev.ringworld.world.RingRiverWater}.
     */
    @Inject(method = "generateCarvers", at = @At("TAIL"))
    private void fillRiverChannel(ChunkAccess chunk, Blender blender, NoiseChunk noise, RandomState state, BiomeManager biomes, WorldGenRegion region, net.minecraft.world.level.levelgen.material.rule.MaterialRule rule, org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        if (geometry == null || !generationSettings.continuousRiver() || RingGenerationBoundary.isExterior(chunk, geometry))
            return;
        RingRiverWater.fill(chunk, new RingMacroTerrain(geometry, generatorSeed, generationSettings), settings.value().seaLevel(), chunk::markPosForPostProcessing);
    }

    @ModifyVariable(method = "iterateNoiseColumn", at = @At("HEAD"), argsOnly = true, name = "blockX")
    private int canonicalizeHeightQueryX(int x) {
        return geometry == null ? x : geometry.wrapBlockX(x);
    }

    @Override
    public @Nullable RingMacroTerrain ringworld$riverTerrain(LevelHeightAccessor heights, RandomState randomState) {
        if (geometry == null || !generationSettings.continuousRiver()) return null;
        NoiseBasedChunkGenerator self = (NoiseBasedChunkGenerator) (Object) this;
        RingRiverCourse.ensure(geometry, generatorSeed, generationSettings, settings.value().seaLevel(), wallStyle.thicknessBlocks(), (x, z) -> self.getBaseHeight(x, z, net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG, heights, randomState));
        return new RingMacroTerrain(geometry, generatorSeed, generationSettings);
    }

    /**
     * Experiment 2026-11-22: build the river course before any NoiseChunk exists on this
     * thread (structure / Atlas height queries arrive here first).
     */
    @Inject(method = "iterateNoiseColumn", at = @At("HEAD"))
    private void ensureRiverCourseForColumn(LevelHeightAccessor heightAccessor, RandomState randomState, int blockX, int blockZ, @Nullable MutableObject<NoiseColumn> columnReference, @Nullable Predicate<BlockState> tester, CallbackInfoReturnable<OptionalInt> cir) {
        ringworld$riverTerrain(heightAccessor, randomState);
    }
}
