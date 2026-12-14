package dev.ringworld.client.mixin;

import dev.ringworld.api.CompatIssues;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TitleScreen.class)
public abstract class TitleScreenMixin extends Screen {
    protected TitleScreenMixin(Component title) {
        super(title);
    }

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void addCompatText(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a, CallbackInfo ci) {
        if (!CompatIssues.MENU_LIST.isEmpty()) {
            int index = 0;
            for (var mod : CompatIssues.MENU_LIST) {
                int x = 5;
                int y = ((font.lineHeight + 2) * index) + 5;
                graphics.text(font, mod.text(), x, y, mod.severity().color(), true);
                index++;
            }
        }
    }
}
