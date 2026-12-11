package dev.ringworld.world;

import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;

/**
 * Authoritative topology operations for the periodic circumference axis.
 *
 * <p>Canonical coordinates select the single stored copy of world data.
 * Chart coordinates are transient continuous client/query coordinates. Live
 * server entities remain canonical; a chart coordinate exists only to select
 * a nearby periodic image without a visual discontinuity.</p>
 */
public record RingTopology(RingGeometry geometry) {
    /**
     * Vanilla searches two blocks beyond an entity query for overlapping section owners.
     */
    public static boolean needsEntityImages(AABB box, RingGeometry geometry) {
        return box.minX < 2.0 || box.maxX > geometry.circumferenceBlocks() - 2.0;
    }

    public List<AABB> entityQueryBoxes(AABB box) {
        int circumference = geometry.circumferenceBlocks();
        if (box.getXsize() >= circumference) {
            return List.of(new AABB(0, box.minY, box.minZ, circumference, box.maxY, box.maxZ));
        }
        AABB base = canonicalBox(box);
        var boxes = new ArrayList<AABB>(3);
        boxes.add(base);
        if (base.minX < 2.0) boxes.add(base.move(circumference, 0, 0));
        if (base.maxX > circumference - 2.0) boxes.add(base.move(-circumference, 0, 0));
        return boxes;
    }

    /**
     * Projects a canonical entity box into the image nearest an observer.
     */
    public AABB projectBoxNear(AABB canonicalBox, double observerChartX) {
        canonicalBox = canonicalBox(canonicalBox);
        double centerX = (canonicalBox.minX + canonicalBox.maxX) * 0.5;
        double projectedCenter = geometry.nearestImageX(centerX, observerChartX);
        return canonicalBox.move(projectedCenter - centerX, 0.0, 0.0);
    }

    /**
     * Moves a small chart-space box onto the single canonical storage plane.
     */
    public AABB canonicalBox(AABB chartBox) {
        if (chartBox.getXsize() >= geometry.circumferenceBlocks()) return chartBox;
        double centerX = (chartBox.minX + chartBox.maxX) * 0.5;
        double canonicalCenter = geometry.wrapX(centerX);
        return chartBox.move(canonicalCenter - centerX, 0.0, 0.0);
    }

}
