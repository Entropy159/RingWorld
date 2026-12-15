package dev.ringworld.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.ringworld.world.RingCompiledSamplers;
import dev.ringworld.world.RingGeometry;
import dev.ringworld.world.RingNoiseRouter;
import dev.ringworld.world.RingRandomStateAccess;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunctionCompiler;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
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
    private volatile RingCompiledSamplers samplers;

    @Override
    public synchronized void ringworld$configureNoise(RingGeometry geometry, long seed, int seaLevel, NoiseRouter router) {
        if (samplers != null && samplers.mapper().matches(geometry, seed, seaLevel, router))
            return;
        samplers = new RingCompiledSamplers(new RingNoiseRouter(geometry, seed, seaLevel, router));
    }

    @ModifyVariable(method = "getSampler", at = @At("HEAD"), argsOnly = true, name = "function")
    private DensityFunction periodicFunction(DensityFunction function) {
        return samplers == null ? function : samplers.mapper().rewrite(function);
    }

    // An optional optimization of the vanilla compiler lookup. The coordinate
    // rewrite above remains mandatory even if a mod replaces the entire call.
    @WrapOperation(method = "getSampler", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/densityfunction/DensityFunctionCompiler;"
                    + "getSampler(Lnet/minecraft/world/level/levelgen/densityfunction/DensityFunction;)"
                    + "Lnet/minecraft/world/level/levelgen/densityfunction/DensitySampler;"))
    private DensitySampler ringworld$compiledSampler(DensityFunctionCompiler compiler, DensityFunction function, Operation<DensitySampler> original) {
        if (samplers == null || compiler.getClass() != DensityFunctionCompiler.class)
            return original.call(compiler, function);
        DensitySampler result = samplers.find(compiler, function);
        if (result != null) return result;
        result = original.call(compiler, function);
        samplers.remember(compiler, function, result);
        return result;
    }
}
