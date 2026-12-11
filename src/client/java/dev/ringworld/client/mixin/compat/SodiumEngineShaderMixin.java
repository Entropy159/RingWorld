package dev.ringworld.client.mixin.compat;

//? if sodium {
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.ringworld.client.compat.SodiumTerrainShaders;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ShaderManager.class)
public abstract class SodiumEngineShaderMixin {
    @ModifyExpressionValue(method = "loadShader", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/packs/resources/Resource;readAllAsString()Ljava/lang/String;"))
    private static String material(String source, Identifier location) {
        return SodiumTerrainShaders.adapt(location, source);
    }
}
//?}