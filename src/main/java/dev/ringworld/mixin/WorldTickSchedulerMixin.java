package dev.ringworld.mixin;

import dev.ringworld.world.RingBlockCoordinates;
import dev.ringworld.world.RingGeometry;
import dev.ringworld.world.RingTickSchedulerAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.world.ticks.LevelTicks;
import net.minecraft.world.ticks.ScheduledTick;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Stores block and fluid ticks under the same canonical chunk as their block data.
 */
@Mixin(LevelTicks.class)
public abstract class WorldTickSchedulerMixin<T> implements RingTickSchedulerAccess {
    @Unique
    private RingGeometry geometry;

    @Override
    public void ringworld$setGeometry(RingGeometry geometry) {
        this.geometry = geometry;
    }

    @ModifyVariable(method = {"hasScheduledTick", "willTickThisTick"}, at = @At("HEAD"), argsOnly = true, name = "pos")
    private BlockPos canonicalTickPosition(BlockPos pos) {
        return wrapTickPosition(pos);
    }

    @Unique
    private BlockPos wrapTickPosition(BlockPos pos) {
        return geometry == null ? pos : geometry.wrapBlockPos(pos);
    }

    @ModifyVariable(method = "schedule", at = @At("HEAD"), argsOnly = true, name = "tick")
    private ScheduledTick<T> canonicalScheduledTick(ScheduledTick<T> tick) {
        BlockPos pos = wrapTickPosition(tick.pos());
        if (pos == tick.pos()) return tick;
        return new ScheduledTick<>(tick.type(), pos, tick.triggerTick(), tick.priority(), tick.subTickOrder());
    }
}
