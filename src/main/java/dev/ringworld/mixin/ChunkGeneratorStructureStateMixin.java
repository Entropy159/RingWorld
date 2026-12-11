package dev.ringworld.mixin;

import dev.ringworld.world.*;
import net.minecraft.core.Holder;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.structure.BuiltinStructureSets;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import net.minecraft.world.level.levelgen.structure.structures.StrongholdStructure;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.Map;
import java.util.function.IntBinaryOperator;

/**
 * Replaces vanilla's unbounded stronghold rings with one in-band canonical start.
 */
@Mixin(ChunkGeneratorStructureState.class)
public abstract class ChunkGeneratorStructureStateMixin implements RingStructureStateAccess {
    @Shadow
    @Final
    private long levelSeed;
    @Shadow
    @Final
    private Map<Structure, List<StructurePlacement>> placementsForStructure;
    @Shadow
    @Final
    private BiomeSource biomeSource;
    @Shadow
    @Final
    private List<Holder<StructureSet>> possibleStructureSets;

    @Unique
    private volatile @Nullable RingGeometry geometry;
    @Unique
    private volatile boolean guaranteeStronghold;
    @Unique
    private volatile double structureExtraFraction;
    @Unique
    private volatile @Nullable List<ChunkPos> strongholdPositions;
    @Unique
    private volatile RingMonumentResolution monument = RingMonumentResolution.disabled();
    @Unique
    private volatile @Nullable StructurePlacement monumentPlacement;
    @Unique
    private volatile @Nullable Structure monumentStructure;
    @Unique
    private volatile int monumentSeaLevel;
    @Unique
    private volatile @Nullable Climate.Sampler monumentClimateSampler;
    @Unique
    private volatile @Nullable IntBinaryOperator monumentFloorHeight;
    @Unique
    private volatile boolean monumentCompatible = true;

    @Override
    public void ringworld$setStructurePolicy(RingGeometry geometry, RingStructurePolicy policy, int generatorSeaLevel, Climate.Sampler periodicClimateSampler, IntBinaryOperator oceanFloorHeight) {
        this.geometry = geometry;
        guaranteeStronghold = policy.guaranteesStronghold();
        structureExtraFraction = policy.structureAbundance().extraFraction();
        strongholdPositions = null;
        monument = policy.oceanMonument();
        monumentSeaLevel = generatorSeaLevel;
        monumentClimateSampler = periodicClimateSampler;
        monumentFloorHeight = oceanFloorHeight;
        monumentCompatible = true;
        bindBuiltinMonumentIdentity();
    }

    @Override
    public RingMonumentResolution ringworld$resolvePendingOceanMonument() {
        if (monument.status() != RingMonumentResolution.Status.PENDING) return monument;
        if (!bindBuiltinMonumentIdentity()) {
            return RingMonumentResolution.unsatisfied(RingMonumentResolution.Reason.BUILTIN_REGISTRY_UNAVAILABLE);
        }
        RingGeometry geometry = this.geometry;
        if (geometry == null)
            return RingMonumentResolution.unsatisfied(RingMonumentResolution.Reason.BUILTIN_REGISTRY_UNAVAILABLE);
        RingMonumentPlacement.SearchResult result = RingMonumentPlacement.findCandidate(levelSeed, geometry, candidate -> monumentPlacement.applyAdditionalChunkRestrictions(candidate.chunkX(), candidate.chunkZ(), levelSeed) && ((net.minecraft.world.level.levelgen.structure.placement.AbstractSpreadingStructurePlacement) monumentPlacement).applyInteractionsWithOtherStructures((ChunkGeneratorStructureState) (Object) this, candidate.chunkX(), candidate.chunkZ()) && validMonumentCandidate(candidate));
        if (result.candidate() != null) return RingMonumentResolution.satisfied(result.candidate());
        if (result.checkedCandidates() == 0)
            return RingMonumentResolution.unsatisfied(RingMonumentResolution.Reason.NO_CANDIDATE_IN_BOUNDS);
        return RingMonumentResolution.unsatisfied(result.searchBoundReached() ? RingMonumentResolution.Reason.SEARCH_BUDGET_EXHAUSTED : RingMonumentResolution.Reason.NO_CANDIDATE_MATCHED_BIOME);
    }

    @Override
    public boolean ringworld$hasCompatibleSavedOceanMonument() {
        if (monument.status() != RingMonumentResolution.Status.SATISFIED) return true;
        if (!bindBuiltinMonumentIdentity()) {
            monumentCompatible = false;
            return false;
        }
        RingMonumentResolution.Candidate saved = monument.candidate();
        monumentCompatible = saved != null && monumentPlacement.applyAdditionalChunkRestrictions(saved.chunkX(), saved.chunkZ(), levelSeed) && ((net.minecraft.world.level.levelgen.structure.placement.AbstractSpreadingStructurePlacement) monumentPlacement).applyInteractionsWithOtherStructures((ChunkGeneratorStructureState) (Object) this, saved.chunkX(), saved.chunkZ()) && validMonumentCandidate(new RingMonumentPlacement.Candidate(saved.chunkX(), saved.chunkZ()));
        return monumentCompatible;
    }

    @Inject(method = "getRingPositionsFor", at = @At("RETURN"), cancellable = true)
    private void guaranteeStronghold(ConcentricRingsStructurePlacement placement, CallbackInfoReturnable<List<ChunkPos>> cir) {
        RingGeometry geometry = this.geometry;
        if (geometry == null || !guaranteeStronghold || !isStrongholdPlacement(placement)) return;

        List<ChunkPos> positions = strongholdPositions;
        if (positions == null) {
            RingStrongholdPlacement.StartChunk start = RingStrongholdPlacement.guaranteedStart(levelSeed, geometry);
            positions = List.of(new ChunkPos(start.chunkX(), start.chunkZ()));
            strongholdPositions = positions;
        }
        cir.setReturnValue(positions);
    }

    @Unique
    private boolean isStrongholdPlacement(StructurePlacement placement) {
        for (Map.Entry<Structure, List<StructurePlacement>> entry : placementsForStructure.entrySet()) {
            if (entry.getKey() instanceof StrongholdStructure && entry.getValue().contains(placement)) return true;
        }
        return false;
    }

    @Override
    public boolean ringworld$isGuaranteedOceanMonumentCandidate(Object placement, int chunkX, int chunkZ) {
        RingMonumentResolution.Candidate candidate = monument.candidate();
        return monument.status() == RingMonumentResolution.Status.SATISFIED && monumentCompatible && placement == monumentPlacement && candidate != null && candidate.chunkX() == chunkX && candidate.chunkZ() == chunkZ;
    }

    @Override
    public boolean ringworld$isAdditionalStructureCandidate(Object placement, int chunkX, int chunkZ) {
        RingGeometry geometry = this.geometry;
        if (structureExtraFraction <= 0.0 || geometry == null || !(placement instanceof RandomSpreadStructurePlacement randomSpread))
            return false;
        for (Holder<StructureSet> holder : possibleStructureSets) {
            StructureSet set = holder.value();
            if (set.placement() != placement) continue;
            var key = holder.unwrapKey().orElse(null);
            if (key == null || !"minecraft".equals(key.identifier().getNamespace())) return false;
            if (holder.unwrapKey().filter(BuiltinStructureSets.OCEAN_MONUMENTS::equals).isPresent()) return false;
            int stableSalt = key.identifier().toString().hashCode();
            return RingStructureDensity.isAdditionalCandidate(levelSeed, geometry, stableSalt, randomSpread.spacing(), randomSpread.separation(), chunkX, chunkZ, structureExtraFraction);
        }
        return false;
    }

    @Unique
    private boolean bindBuiltinMonumentIdentity() {
        Holder<StructureSet> setHolder = possibleStructureSets.stream().filter(holder -> holder.unwrapKey().filter(BuiltinStructureSets.OCEAN_MONUMENTS::equals).isPresent()).findFirst().orElse(null);
        if (setHolder == null) return false;
        StructureSet set = setHolder.value();
        Holder<Structure> structureHolder = set.structures().stream().map(StructureSet.StructureSelectionEntry::structure).filter(holder -> holder.unwrapKey().filter(BuiltinStructures.OCEAN_MONUMENT::equals).isPresent()).findFirst().orElse(null);
        if (structureHolder == null) return false;
        monumentPlacement = set.placement();
        monumentStructure = structureHolder.value();
        return true;
    }

    @Unique
    private boolean validMonumentCandidate(RingMonumentPlacement.Candidate candidate) {
        RingGeometry geometry = this.geometry;
        Structure monument = monumentStructure;
        Climate.Sampler climateSampler = monumentClimateSampler;
        IntBinaryOperator floorHeight = monumentFloorHeight;
        if (geometry == null || monument == null || climateSampler == null || floorHeight == null || !RingMonumentPlacement.isConservativelyInBounds(candidate, geometry))
            return false;
        int anchorX = candidate.chunkX() * 16 + 8;
        int anchorZ = candidate.chunkZ() * 16 + 8;
        int anchorY = floorHeight.applyAsInt(anchorX, anchorZ);
        int seaLevel = monumentSeaLevel;
        Holder<Biome> anchor = biomeSource.createResolver(monumentClimateSampler).getNoiseBiome(Math.floorDiv(anchorX, 4), Math.floorDiv(anchorY, 4), Math.floorDiv(anchorZ, 4));
        if (!monument.biomes().contains(anchor)) return false;
        return biomeSource.createResolver(monumentClimateSampler).getBiomesWithin(candidate.chunkX() * 16 + 9, seaLevel, candidate.chunkZ() * 16 + 9, RingMonumentPlacement.SURROUNDING_BIOME_RADIUS_BLOCKS).stream().allMatch(biome -> biome.is(BiomeTags.REQUIRED_OCEAN_MONUMENT_SURROUNDING));
    }

}
