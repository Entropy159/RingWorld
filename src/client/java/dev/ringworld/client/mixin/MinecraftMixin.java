package dev.ringworld.client.mixin;

import dev.ringworld.client.RingWorldClientSession;
import dev.ringworld.client.render.RingSurfaceTextureRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Clears static RingWorld state whenever Minecraft tears down a world.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
    @Inject(method = "disconnect(Lnet/minecraft/client/gui/screens/Screen;ZZ)V", at = @At("HEAD"))
    private void clearDisconnectSession(Screen nextScreen, boolean keepResourcePacks, boolean showDisconnectScreen, CallbackInfo ci) {
        RingWorldClientSession.clear();
    }

    @Inject(method = "clearClientLevel", at = @At("HEAD"))
    private void clearClientSession(Screen nextScreen, CallbackInfo ci) {
        RingWorldClientSession.clear();
    }

    @Inject(method = "onResourceLoadFinished", at = @At("HEAD"))
    private void refreshAtlasMaterials(CallbackInfo ci) {
        // The loaded pack owns the block models and sprite colors used by Atlas walls.
        if (((Minecraft) (Object) this).level != null) RingSurfaceTextureRenderer.clear();
    }

    @Inject(method = "close", at = @At("HEAD"))
    private void closeAtlas(CallbackInfo ci) {
        RingSurfaceTextureRenderer.clear();
    }
}
