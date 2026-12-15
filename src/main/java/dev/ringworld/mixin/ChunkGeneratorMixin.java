package dev.ringworld.mixin;

import dev.ringworld.api.RingWorldApi;
import dev.ringworld.world.RingGeometry;
import dev.ringworld.world.RingWorldGeneratorAccess;
import dev.ringworld.world.wall.RingGenerationBoundary;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.levelgen.blending.Blender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keeps finite-band mutations in the asynchronous generation pipeline.
 */
@Mixin(ChunkGenerator.class)
public abstract class ChunkGeneratorMixin {
    @Inject(method = "applyBiomeDecoration", at = @At("HEAD"), cancellable = true)
    private void skipExteriorFeatures(WorldGenLevel world, ChunkAccess chunk, StructureManager structures, CallbackInfo ci) {
        RingWorldGeneratorAccess access = access();
        if (access == null) return;
        RingGeometry geometry = access.ringworld$getGeometry();
        if (geometry == null || !RingGenerationBoundary.isExterior(chunk, geometry)) return;
        // An adjacent interior feature can spill a few blocks into this chunk
        // before its own feature stage. Clear those off-thread, then leave the
        // exterior empty without scheduling live chunk updates.
        RingGenerationBoundary.clearExterior(chunk);
        ci.cancel();
    }

    @Inject(method = "applyBiomeDecoration", at = @At("TAIL"))
    private void buildRimAfterFeatures(WorldGenLevel world, ChunkAccess chunk, StructureManager structures, CallbackInfo ci) {
        RingWorldGeneratorAccess access = access();
        if (access == null) return;
        RingGeometry geometry = access.ringworld$getGeometry();
        if (geometry != null) {
            RingGenerationBoundary.installRim(chunk, geometry, access.ringworld$getWallHeight(), access.ringworld$getWallStyle(), world.getSeed());
            RingGenerationBoundary.installUnderside(chunk, geometry, access.ringworld$getWallStyle(), world.getSeed());
        }
    }

    @Redirect(method = "doCreateBiomes", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/ChunkGenerator;decorateBiomeResolver(Lnet/minecraft/world/level/levelgen/blending/Blender;Lnet/minecraft/world/level/chunk/ChunkAccess;Lnet/minecraft/world/level/biome/BiomeResolver;)Lnet/minecraft/world/level/biome/BiomeResolver;"))
    private BiomeResolver outsideVoid(ChunkGenerator instance, Blender blender, ChunkAccess protoChunk, BiomeResolver biomeResolver) {
        var access = access();
        if (access != null) {
            var geometry = access.ringworld$getGeometry();
            if (geometry != null) {
                return (qx, qy, qz) -> {
                    var z = QuartPos.toBlock(qz);
                    return !geometry.isInsideWidth(z) && protoChunk instanceof ImposterProtoChunk chunk ? RingWorldApi.getOutsideBiome(chunk.getWrapped().getLevel().registryAccess()) : biomeResolver.getNoiseBiome(qx, qy, qz);
                };
            }
        }
        return biomeResolver;
    }

    @Unique
    private RingWorldGeneratorAccess access() {
        return (Object) this instanceof RingWorldGeneratorAccess access ? access : null;
    }
}
