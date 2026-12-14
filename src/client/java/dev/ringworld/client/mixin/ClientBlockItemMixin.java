package dev.ringworld.client.mixin;

import dev.ringworld.client.ClientRingState;
import dev.ringworld.world.RingBuildingPlacement;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Prevent client prediction of a placement the authoritative server rejects.
 */
@Mixin(BlockItem.class)
public abstract class ClientBlockItemMixin {
    @Inject(method = "canPlace", at = @At("HEAD"), cancellable = true)
    private void placementPolicy(BlockPlaceContext context, BlockState state, CallbackInfoReturnable<Boolean> cir) {
        var config = ClientRingState.config();
        if (config == null) return;
        if (context.getLevel().isClientSide() && context.getPlayer() != null && !RingBuildingPlacement.allows(config.allowBuildingOutside(), config.geometry(), context))
            cir.setReturnValue(false);
    }
}
