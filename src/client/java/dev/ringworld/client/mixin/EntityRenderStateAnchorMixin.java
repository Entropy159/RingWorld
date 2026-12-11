package dev.ringworld.client.mixin;

import dev.ringworld.client.render.RingRenderAnchor;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * Carries the render anchor's interpolated position from extraction to submit.
 */
@Mixin(EntityRenderState.class)
public abstract class EntityRenderStateAnchorMixin implements RingRenderAnchor.Holder {
    @Unique
    @Nullable
    private Vec3 anchorPosition;
    @Unique
    private boolean cameraGroup;

    @Override
    public void ringworld$setRenderAnchor(@Nullable Vec3 interpolatedAnchorPosition) {
        anchorPosition = interpolatedAnchorPosition;
    }

    @Override
    @Nullable
    public Vec3 ringworld$renderAnchor() {
        return anchorPosition;
    }

    @Override
    public void ringworld$setCameraGroup(boolean cameraGroup) {
        this.cameraGroup = cameraGroup;
    }

    @Override
    public boolean ringworld$cameraGroup() {
        return cameraGroup;
    }
}
