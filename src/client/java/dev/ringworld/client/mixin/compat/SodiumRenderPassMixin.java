package dev.ringworld.client.mixin.compat;

//? if sodium {
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.ringworld.client.render.RingRenderUniforms;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import com.llamalad7.mixinextras.sugar.Local;

@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.DefaultChunkRenderer", remap = false)
public abstract class SodiumRenderPassMixin {
    // Sodium may bind other slices later in this pass. Add ours once.
    @Inject(method = "render", at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/commands/RenderPass;setUniform(Ljava/lang/String;Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;)V", ordinal = 0, shift = At.Shift.AFTER))
    private void bind(CallbackInfo ci, @Local(argsOnly = true, name = "pass") RenderPass pass) {
        pass.setUniform("Globals", RenderSystem.getGlobalSettingsUniform());
        RingRenderUniforms.bind(pass);
    }
}
//?}