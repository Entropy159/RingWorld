package dev.ringworld.client.mixin;

import dev.ringworld.client.ClientRingState;
import dev.ringworld.world.RingBuildingPlacement;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Direct player fluid placement follows the same outside-building policy.
 */
@Mixin(BucketItem.class)
public abstract class ClientBucketItemMixin {
    @Inject(method = "emptyContents", at = @At("HEAD"), cancellable = true)
    private void placementPolicy(LivingEntity actor, Level world, BlockPos pos, BlockHitResult hit, CallbackInfoReturnable<Boolean> cir) {
        var config = ClientRingState.config();
        if (config == null) return;
        if (actor instanceof Player && world.isClientSide() && !RingBuildingPlacement.allows(config.allowBuildingOutside(), config.geometry(), pos.getZ()))
            cir.setReturnValue(false);
    }
}
