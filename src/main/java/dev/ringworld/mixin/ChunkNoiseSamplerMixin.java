package dev.ringworld.mixin;

import dev.ringworld.world.RingGeometry;
import dev.ringworld.world.RingNoiseRouter;
import dev.ringworld.world.RingRandomStateAccess;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * 26.3 routes terrain, climate, aquifer, ore and material functions here.
 */
@Mixin(RandomState.class)
public abstract class ChunkNoiseSamplerMixin implements RingRandomStateAccess {
    @Unique
    private volatile RingNoiseRouter mapper;

    @Override
    public synchronized void ringworld$configureNoise(RingGeometry geometry, long seed, int seaLevel, NoiseRouter router) {
        if (mapper != null && mapper.matches(geometry, seed, seaLevel, router))
            return;
        mapper = new RingNoiseRouter(geometry, seed, seaLevel, router);
    }

    @ModifyVariable(method = "getSampler", at = @At("HEAD"), argsOnly = true, name = "function")
    private DensityFunction periodicFunction(DensityFunction function) {
        RingNoiseRouter mapper = this.mapper;
        return mapper == null ? function : mapper.rewrite(function);
    }
}
