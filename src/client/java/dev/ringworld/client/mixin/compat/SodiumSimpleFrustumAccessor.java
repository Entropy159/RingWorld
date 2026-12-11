package dev.ringworld.client.mixin.compat;

//? if sodium {
import org.joml.FrustumIntersection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.viewport.frustum.SimpleFrustum", remap = false)
public interface SodiumSimpleFrustumAccessor {
    @Accessor("frustum")
    FrustumIntersection getFrustum();
}
//?}