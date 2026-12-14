package dev.ringworld.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.ringworld.client.ClientOrbitalDay;
import dev.ringworld.client.ClientRingState;
import dev.ringworld.client.RingLocalClock;
import dev.ringworld.world.RingGeometry;
import dev.ringworld.world.RingOrbitalDay;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightmapRenderStateExtractor;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeProbe;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Orbital day: sky light high above the surface. The lightmap's sky factor and sky
 * light colour follow local time at the camera's longitude, which is right on the
 * ground. Higher up the ring hides the star for less of the day, and near the axis
 * never: see {@link ClientOrbitalDay#altitudeDaylight}. Only the light changes; the
 * sky, the stars and the sun's position still follow local time.
 */
@Mixin(LightmapRenderStateExtractor.class)
public abstract class LightmapAltitudeDaylightMixin {
    @WrapOperation(method = "extract", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/attribute/EnvironmentAttributeProbe;getValue(Lnet/minecraft/world/attribute/EnvironmentAttribute;F)Ljava/lang/Object;"))
    private Object altitudeDaylight(EnvironmentAttributeProbe probe, EnvironmentAttribute<?> attribute, float partialTick, Operation<Object> original) {
        Object value = original.call(probe, attribute, partialTick);
        boolean factor = attribute == EnvironmentAttributes.SKY_LIGHT_FACTOR;
        if (!factor && attribute != EnvironmentAttributes.SKY_LIGHT_COLOR) return value;
        double daylight = daylight(partialTick);
        if (!(daylight > 0.0)) return value;
        if (factor && value instanceof Float night) {
            return night + (1.0F - night) * (float) daylight;
        }
        if (!factor && value instanceof Vector3fc night) {
            return new Vector3f(night).lerp(LightmapRenderStateExtractor.WHITE, (float) daylight);
        }
        return value;
    }

    @Unique
    private static double daylight(float partialTick) {
        if (!RingLocalClock.orbitalActive()) return 0.0;
        Minecraft client = Minecraft.getInstance();
        RingGeometry geometry = ClientRingState.geometry();
        if (geometry == null || client.level == null || client.gameRenderer == null) return 0.0;
        Vec3 camera = client.gameRenderer.mainCamera().position();
        // The overworld clock already reports local time at the camera (RingLocalClock).
        double local = Math.floorMod(client.level.getDefaultClockTime(), RingOrbitalDay.DAY_TICKS) + partialTick;
        return ClientOrbitalDay.altitudeDaylight(geometry.radius(), geometry.physicalRadiusAt(camera.y), geometry.maxWidthZ() + 1.0 - camera.z, local);
    }
}
