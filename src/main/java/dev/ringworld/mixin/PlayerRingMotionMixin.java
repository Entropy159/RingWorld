package dev.ringworld.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.ringworld.world.RingPlayerMotion;
import dev.ringworld.world.RingVehicleMotion;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Scales the X part of a free player's own move by the ring axis motion scale
 * ({@code RingPlayerMotion.scaleSelfMove}).
 *
 * <p>{@code Entity.move(MoverType.SELF, delta)} is the one place every
 * self-propelled player move goes through: air, elytra, fluids and creative
 * flight all compute their velocity first and then hand it to this call as the
 * tick's displacement. Scaling the argument here, and not the velocity, keeps
 * drag, glide and fall damage physical while collision runs against the scaled
 * path. Players are simulated only by their own client ({@code SELF} is not a
 * server-and-client mover type), so this runs for the local player; the server
 * replays the client's resulting displacement with {@code MoverType.PLAYER},
 * which is left alone, and widens its speed check to match
 * ({@code ServerPlayNetworkHandlerMixin}).</p>
 *
 * <p>A vehicle controlled by a player (a ridden happy ghast, for example) gets
 * the same scaling on the instance that simulates it, which is the
 * controlling client ({@code RingVehicleMotion.scaleSelfMove}); the server
 * replays its {@code ServerboundMoveVehiclePacket} with {@code MoverType.PLAYER}.
 * Any other entity returns after a passenger-list check.</p>
 */
@Mixin(Entity.class)
public abstract class PlayerRingMotionMixin {
    @ModifyVariable(method = "move", at = @At("HEAD"), argsOnly = true, name = "delta")
    private Vec3 ringworld$scaleFreePlayerMove(Vec3 delta, @Local(argsOnly = true, name = "moverType") MoverType moverType) {
        if (moverType != MoverType.SELF) return delta;
        if ((Object) this instanceof Player player) return RingPlayerMotion.scaleSelfMove(player, delta);
        return RingVehicleMotion.scaleSelfMove((Entity) (Object) this, delta);
    }
}
