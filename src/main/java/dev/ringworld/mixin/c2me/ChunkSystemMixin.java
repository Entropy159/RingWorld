package dev.ringworld.mixin.c2me;

//? if c2me {
/*import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import dev.ringworld.api.RingWorldApi;
import dev.ringworld.server.C2meRingPeriod;
import dev.ringworld.server.RingWorldServer;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.world.level.Level;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "com.ishland.c2me.rewrites.chunksystem.common.TheChunkSystem", remap = false)
public abstract class ChunkSystemMixin implements C2meRingPeriod {
    @Shadow
    @Final
    private ChunkMap tacs;

    @Unique
    private C2meRingPeriod lockManager;

    @WrapWithCondition(method = "<init>", at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD, target = "Lcom/ishland/c2me/rewrites/chunksystem/common/TheChunkSystem;schedulingManager:Lcom/ishland/c2me/base/common/scheduler/SchedulingManager;"))
    private boolean rememberLockManager(@Coerce Object owner, @Coerce Object manager) {
        lockManager = (C2meRingPeriod) manager;
        return true;
    }

    // Vanilla publishes ticket levels on the owning server thread, before creating holders.
    @Inject(method = "vanillaIf$setLevel", at = @At("HEAD"))
    private void bindWorld(long pos, int level, CallbackInfoReturnable<?> ci) {
        if (ringworld$period() != 0) return;
        var world = ((ChunkMapLevelAccessor) tacs).ringworld$level();
        if (!RingWorldApi.isRingWorld(world)) return;
        int period = RingWorldServer.geometryFor(world).circumferenceChunks();
        lockManager.ringworld$setPeriod(period);
        ringworld$setPeriod(period);
    }

    @Inject(method = {"onItemConstruct", "onItemCreation"}, at = @At("HEAD"))
    private void bindHolder(@Coerce Object holder, CallbackInfo ci) {
        ((C2meRingPeriod) holder).ringworld$setPeriod(ringworld$period());
    }
}
*///?}