package dev.ringworld.mixin.c2me;

//? if c2me {
/*import dev.ringworld.server.C2meRingPeriod;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(targets = {"com.ishland.c2me.rewrites.chunksystem.common.TheChunkSystem", "com.ishland.c2me.base.common.scheduler.SchedulingManager", "com.ishland.flowsched.scheduler.ItemHolder"}, remap = false)
public abstract class PeriodMixin implements C2meRingPeriod {
    @Unique
    private volatile int period;

    @Override
    public int ringworld$period() {
        return period;
    }

    @Override
    public void ringworld$setPeriod(int chunks) {
        period = chunks;
    }
}
*///?}