package dev.ringworld.mixin.c2me;

//? if c2me {
/*import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.ringworld.server.C2meRingPeriod;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

@Mixin(targets = "com.ishland.c2me.rewrites.chunksystem.common.NewChunkStatus", remap = false)
public abstract class DependencyMixin {
    @ModifyExpressionValue(method = "relativeToAbsoluteDependencies", at = @At(value = "NEW", target = "net/minecraft/world/level/ChunkPos"))
    private static ChunkPos dependency(ChunkPos absolute, @Coerce Object holder) {
        return ((C2meRingPeriod) holder).ringworld$canonical(absolute);
    }
}
*///?}