package dev.ringworld.client.mixin;

import dev.ringworld.client.RingWorldCreationScreen;
import dev.ringworld.client.RingWorldEditorScreen;
import dev.ringworld.world.RingWorldConfig;
import dev.ringworld.world.RingWorldCreationUiModel;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.layouts.LayoutElement;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Adds an explicit immutable RingWorld layout editor to world creation.
 */
@Mixin(CreateWorldScreen.class)
public abstract class CreateWorldScreenMixin extends Screen implements RingWorldCreationScreen.LayoutButtonOwner {
    @Unique
    private Button layoutButton;
    @Unique
    private String appliedPreviewSeed;

    protected CreateWorldScreenMixin(Component title) {
        super(title);
    }

    @Redirect(method = "init", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/layouts/HeaderAndFooterLayout;addToFooter(Lnet/minecraft/client/gui/layouts/LayoutElement;)Lnet/minecraft/client/gui/layouts/LayoutElement;"))
    private LayoutElement addLayoutButton(HeaderAndFooterLayout layout, LayoutElement footerElement) {
        RingWorldConfig config = RingWorldConfig.load();
        LinearLayout footer = (LinearLayout) footerElement;
        layoutButton = footer.addChild(Button.builder(buttonLabel(config), button -> minecraft.gui.setScreen(new RingWorldEditorScreen(this))).width(120).build());
        layoutButton.setTooltip(buttonTooltip(config));
        return layout.addToFooter(footerElement);
    }

    @Override
    public void ringworld$refreshLayoutButton() {
        if (layoutButton == null) return;
        RingWorldConfig config = RingWorldConfig.load();
        Component message = buttonLabel(config);
        layoutButton.setTooltip(buttonTooltip(config));
        if (!layoutButton.getMessage().equals(message)) {
            layoutButton.setMessage(message);
        }
    }

    @Unique
    private static Component buttonLabel(RingWorldConfig config) {
        String size = "Custom";
        for (RingWorldCreationUiModel.Preset preset : new RingWorldCreationUiModel.Preset[]{RingWorldCreationUiModel.SMALL, RingWorldCreationUiModel.MEDIUM, RingWorldCreationUiModel.LARGE}) {
            if (config.circumferenceBlocks() == preset.circumferenceBlocks() && config.widthBlocks() == preset.widthBlocks() && config.wallHeightBlocks() == preset.wallHeightBlocks()) {
                size = preset.label();
                break;
            }
        }
        return Component.literal("RingWorld: " + size);
    }

    @Unique
    private static Tooltip buttonTooltip(RingWorldConfig config) {
        return Tooltip.create(Component.literal("RingWorld: %,d × %,d blocks; wall height %d".formatted(config.circumferenceBlocks(), config.widthBlocks(), config.wallHeightBlocks())));
    }

    @Override
    public String ringworld$seedText() {
        return ((CreateWorldScreen) (Object) this).getUiState().getSeed();
    }

    @Override
    public long ringworld$resolvedSeed() {
        return ((CreateWorldScreen) (Object) this).getUiState().getSettings().options().seed();
    }

    @Override
    public void ringworld$setSeedText(String seed) {
        ((CreateWorldScreen) (Object) this).getUiState().setSeed(seed);
    }

    @Override
    public void ringworld$setPreviewSeedText(String seed) {
        appliedPreviewSeed = seed;
        ringworld$setSeedText(seed);
    }

    @Override
    public boolean ringworld$hasAppliedPreviewSeed() {
        if (appliedPreviewSeed != null && !appliedPreviewSeed.equals(ringworld$seedText())) {
            appliedPreviewSeed = null;
        }
        return appliedPreviewSeed != null;
    }

    @Override
    public WorldCreationContext ringworld$creationContext() {
        return ((CreateWorldScreen) (Object) this).getUiState().getSettings();
    }

    @Override
    public boolean ringworld$layoutButtonReadyForAutomation() {
        return layoutButton != null;
    }

    @Override
    public void ringworld$openLayoutEditorForAutomation() {
        if (layoutButton == null) {
            throw new IllegalStateException("RingWorld layout footer button was not initialized");
        }
        minecraft.gui.setScreen(new RingWorldCreationScreen(this));
    }

    @Override
    public void ringworld$openNewEditorForAutomation() {
        if (layoutButton == null) {
            throw new IllegalStateException("RingWorld layout footer button was not initialized");
        }
        layoutButton.onPress(RingWorldCreationScreen.AutomationInput.INSTANCE);
    }

    @Override
    public Component ringworld$layoutButtonMessageForAutomation() {
        if (layoutButton == null) {
            throw new IllegalStateException("RingWorld layout footer button was not initialized");
        }
        return layoutButton.getMessage();
    }
}
