package dev.ringworld.client.mixin.compat;

//? if sodium {

import dev.ringworld.client.ClientRingState;
import dev.ringworld.client.RingDistortionTuning;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Refresh only visibility when a stationary player's projection settings change.
 */
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager", remap = false)
public abstract class SodiumProjectionChangesMixin {
    @Shadow
    public abstract void markGraphDirty();

    @Unique
    private boolean initialized, enabled;
    @Unique
    private int chunks;

    @Inject(method = "needsUpdate", at = @At("HEAD"))
    private void projectionChanged(CallbackInfoReturnable<Boolean> cir) {
        if (ClientRingState.geometry() == null) return;
        boolean enabled = RingDistortionTuning.enabled();
        int chunks = RingDistortionTuning.chunks();
        if (!initialized || enabled != this.enabled || chunks != this.chunks) {
            initialized = true;
            this.enabled = enabled;
            this.chunks = chunks;
            markGraphDirty();
        }
    }
}
//?}