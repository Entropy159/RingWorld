package dev.ringworld.client.mixin;

import dev.ringworld.client.RingLocalClock;
import net.minecraft.client.ClientClockManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Orbital day: the overworld clock reports local time at the camera; see {@link RingLocalClock}.
 */
@Mixin(ClientClockManager.ClientClockInstance.class)
public abstract class ClientClockInstanceMixin implements RingLocalClock.Marked {
    @Unique
    private boolean overworld;

    @Override
    public void ringworld$markRing() {
        overworld = true;
    }

    @Override
    public boolean ringworld$isRing() {
        return overworld;
    }

    @Inject(method = "totalTicks", at = @At("RETURN"), cancellable = true)
    private void localTime(CallbackInfoReturnable<Long> cir) {
        if (overworld) cir.setReturnValue(RingLocalClock.adjust(cir.getReturnValueJ()));
    }
}
