package dev.ringworld.client.mixin.compat;

//? if sodium {

import dev.ringworld.client.ClientRingState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Newer Sodium snapshots the supplied policy into its asynchronous cull task.
 */
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager", remap = false)
public abstract class SodiumOcclusionMixin {
    @ModifyVariable(method = "prepareRenderTrees", at = @At("HEAD"), argsOnly = true, name = "useOcclusionCulling")
    private boolean curvedVisibility(boolean useOcclusionCulling) {
        return ClientRingState.geometry() == null && useOcclusionCulling;
    }
}
//?}