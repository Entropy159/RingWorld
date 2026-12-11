package dev.ringworld.mixin;

import dev.ringworld.api.RingWorldApi;
import net.minecraft.advancements.triggers.CriteriaTriggers;
import net.minecraft.advancements.triggers.PlayerTrigger;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Avoid forcing structure chunk lookups on the first location check after movement.
 */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerLocationWorkMixin {
    @Unique
    private long lastLocationChunk = Long.MIN_VALUE;
    @Unique
    private boolean locationDeferred;

    @Redirect(method = "doTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/advancements/triggers/PlayerTrigger;trigger(Lnet/minecraft/server/level/ServerPlayer;)V"))
    private void locationAfterTickets(PlayerTrigger trigger, ServerPlayer player) {
        if (trigger == CriteriaTriggers.LOCATION && RingWorldApi.isRingWorld(player.level())) {
            long chunk = player.chunkPosition().pack();
            boolean moved = lastLocationChunk != chunk;
            lastLocationChunk = chunk;
            if (moved && !locationDeferred) {
                locationDeferred = true;
                return; // Retry once at the next vanilla check; continuous movement cannot starve it.
            }
            locationDeferred = false;
        }
        trigger.trigger(player);
    }
}
