package dev.ringworld.client.mixin;

import dev.ringworld.client.ClientRingState;
import dev.ringworld.client.render.CurvedRingFrustum;
import dev.ringworld.world.RingGeometry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Makes terrain visibility use the same cylindrical space as its shader.
 */
@Mixin(SectionOcclusionGraph.class)
public abstract class ChunkRenderingDataPreparerMixin {
    /**
     * Vanilla's smart section occlusion propagates visibility through a flat
     * six-face graph. A mountain can therefore stop traversal to sections
     * which the cylindrical transform later bends back into view. Use
     * vanilla's supported non-occluding traversal for the RingWorld only;
     * render distance and the curved frustum still reject irrelevant
     * sections.
     */
    @ModifyVariable(method = "runUpdates", at = @At("HEAD"), argsOnly = true, name = "smartCull")
    private boolean disableFlatSectionOcclusion(boolean useOcclusionCulling) {
        return ClientRingState.geometry() == null && useOcclusionCulling;
    }

    @ModifyArg(method = "addSectionsInFrustum", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/Octree;visitNodes(Lnet/minecraft/client/renderer/Octree$OctreeVisitor;Lnet/minecraft/client/renderer/culling/Frustum;I)V"), index = 1)
    private Frustum curveCollectedChunkFrustum(Frustum frustum) {
        return wrap(frustum);
    }

    @Inject(method = "offsetFrustum", at = @At("RETURN"), cancellable = true, require = 0)
    private static void curveOffsetFrustum(Frustum original, CallbackInfoReturnable<Frustum> cir) {
        cir.setReturnValue(wrap(cir.getReturnValue()));
    }

    @Unique
    private static Frustum wrap(Frustum frustum) {
        if (frustum instanceof CurvedRingFrustum) return frustum;
        RingGeometry geometry = ClientRingState.terrainGeometry();
        Minecraft client = Minecraft.getInstance();
        if (geometry == null || client.gameRenderer == null || !client.gameRenderer.mainCamera().isInitialized())
            return frustum;
        Vec3 cameraPosition = client.gameRenderer.mainCamera().position();
        return new CurvedRingFrustum(frustum, geometry, cameraPosition);
    }
}
