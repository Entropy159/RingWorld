package dev.ringworld.mixin;

import dev.ringworld.api.RingWorldApi;
import dev.ringworld.server.RingWorldServer;
import dev.ringworld.world.RingBlockCoordinates;
import dev.ringworld.world.RingGeometry;
import dev.ringworld.world.RingMapCompassSupport;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.saveddata.maps.*;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

import java.util.Map;

/**
 * Calculates player, banner, and frame map-decoration X from a nearest image.
 */
@Mixin(MapItemSavedData.class)
public abstract class MapItemSavedDataMixin {
    @Final
    @Shadow
    public int centerX;
    @Final
    @Shadow
    public ResourceKey<Level> dimension;
    @Final
    @Shadow
    public byte scale;
    @Final
    @Shadow
    private Map<String, MapBanner> bannerMarkers;
    @Final
    @Shadow
    private Map<String, MapFrame> frameMarkers;
    @Unique
    private RingGeometry decorationGeometry;
    @Unique
    private double decorationCanonicalX;
    @Unique
    private boolean storedDecorationImagesAligned;

    @Invoker("addDecoration")
    protected abstract void invokeAddDecoration(Holder<MapDecorationType> type, LevelAccessor level, String key, double xPos, double zPos, double yRot, Component name);

    /**
     * Captures the unrounded source X before vanilla reduces it to a float delta.
     */
    @Inject(method = "addDecoration", at = @At("HEAD"))
    private void captureDecorationContext(Holder<MapDecorationType> type, LevelAccessor level, String key, double xPos, double zPos, double yRot, Component name, CallbackInfo ci) {
        decorationGeometry = level instanceof ServerLevel world && RingWorldApi.isRingWorld(world) && RingWorldApi.isRingWorld(world.getServer().getLevel(dimension)) ? RingWorldServer.geometryFor(world) : null;
        decorationCanonicalX = xPos;
    }

    @ModifyArgs(method = "addDecoration", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/saveddata/maps/MapItemSavedData;calculateDecorationLocationAndType(Lnet/minecraft/core/Holder;Lnet/minecraft/world/level/LevelAccessor;DFF)Lnet/minecraft/world/level/saveddata/maps/MapItemSavedData$MapDecorationLocation;"))
    private void nearestDecorationImage(Args args) {
        RingGeometry geometry = decorationGeometry;
        if (geometry == null) return;
        int scaling = 1 << scale;
        args.set(3, RingMapCompassSupport.nearestMapDecorationDeltaX(geometry, centerX, scaling, decorationCanonicalX));
    }

    @Inject(method = "addDecoration", at = @At("RETURN"))
    private void clearDecorationContext(Holder<MapDecorationType> type, LevelAccessor level, String key, double xPos, double zPos, double yRot, Component name, CallbackInfo ci) {
        decorationGeometry = null;
    }

    /**
     * Applies the nearest-image rule before vanilla's banner in-map gate.
     */
    @Redirect(method = "toggleBanner", at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;getX()I"))
    private int nearestBannerGateX(BlockPos pos, LevelAccessor level, BlockPos requestedPos) {
        if (!(level instanceof ServerLevel world) || !RingWorldApi.isRingWorld(world) || !RingWorldApi.isRingWorld(world.getServer().getLevel(dimension))) {
            return pos.getX();
        }
        return RingBlockCoordinates.nearestImageBlockX(pos.getX(), centerX, RingWorldServer.geometryFor(world));
    }

    /**
     * Saved banner/frame markers are reconstructed before vanilla has a world
     * reference. Reapply them once when a carried Overworld map first has one,
     * so old saved decorations receive the same nearest-image calculation.
     */
    @Inject(method = "tickCarriedBy", at = @At("TAIL"))
    private void alignStoredDecorationImages(Player player, ItemStack map, ItemFrame frame, CallbackInfo ci) {
        if (storedDecorationImagesAligned || !(player.level() instanceof ServerLevel world) || !RingWorldApi.isRingWorld(world) || !RingWorldApi.isRingWorld(world.getServer().getLevel(dimension)))
            return;

        for (MapBanner banner : bannerMarkers.values()) {
            invokeAddDecoration(banner.getDecoration(), world, banner.getId(), banner.pos().getX(), banner.pos().getZ(), 180.0, banner.name().orElse(null));
        }
        for (MapFrame storedFrame : frameMarkers.values()) {
            invokeAddDecoration(MapDecorationTypes.FRAME, world, "frame-" + storedFrame.entityId(), storedFrame.pos().getX(), storedFrame.pos().getZ(), storedFrame.rotation(), null);
        }
        storedDecorationImagesAligned = true;
    }
}
