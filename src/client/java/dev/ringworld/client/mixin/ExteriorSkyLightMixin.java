package dev.ringworld.client.mixin;

import dev.ringworld.client.ClientRingState;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.lighting.LightEngine;
import net.minecraft.world.level.lighting.SkyLightEngine;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The unsent finite exterior is open sky, not an unlit unloaded interior. So is
 * everything above the world top: the light storage looks positions up by their
 * packed form, which keeps only 12 bits of Y, so Y 2048 to 4095 read as far below
 * the world (dark) and Y 4096 up read the column 4096 blocks lower. Entities that
 * high (on the way to the ring axis) turned black; block light there is none.
 * The first 16 blocks above the top are left alone: vanilla keeps a real light
 * section there, which lights whatever stands on a build-limit platform.
 */
@Mixin(LightEngine.class)
public abstract class ExteriorSkyLightMixin {
    @Shadow
    @Final
    protected LightChunkGetter chunkSource;

    @Inject(method = "getLightValue", at = @At("HEAD"), cancellable = true)
    private void lightExteriorSky(BlockPos pos, CallbackInfoReturnable<Integer> cir) {
        var geometry = ClientRingState.geometry();
        if (geometry == null || !(chunkSource.getLevel() instanceof ClientLevel level)) return;
        boolean sky = (Object) this instanceof SkyLightEngine;
        if (pos.getY() > level.getMaxY() + 16) {
            cir.setReturnValue(sky ? 15 : 0);
        } else if (sky && (pos.getZ() < geometry.minWidthZ() || pos.getZ() > geometry.maxWidthZ())) {
            cir.setReturnValue(15);
        }
    }
}
