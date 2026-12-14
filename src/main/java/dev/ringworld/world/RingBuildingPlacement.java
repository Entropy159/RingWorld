package dev.ringworld.world;

import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.BedBlock;

/**
 * Check both halves of a bed before placing either, including a crossing head.
 */
public final class RingBuildingPlacement {
    public static boolean allows(boolean enabled, RingGeometry geometry, BlockPlaceContext context) {
        return allows(enabled, geometry, context.getClickedPos().getZ()) && (!(context.getItemInHand().getItem() instanceof BlockItem item && item.getBlock() instanceof BedBlock) || allows(enabled, geometry, context.getClickedPos().relative(context.getHorizontalDirection()).getZ()));
    }

    public static boolean allows(boolean enabled, RingGeometry geometry, int z) {
        return enabled || z >= geometry.minWidthZ() && z <= geometry.maxWidthZ();
    }
}
