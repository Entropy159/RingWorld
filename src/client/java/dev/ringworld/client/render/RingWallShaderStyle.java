package dev.ringworld.client.render;

import dev.ringworld.config.WallSettings;
import dev.ringworld.world.wall.RingGenerationBoundary;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;

/**
 * Derives Atlas-wall shader inputs from the real generated block palette.
 */
public final class RingWallShaderStyle {
    private static final int MAX_SHADER_MATERIALS = 5;

    public static int vertexColor(WallSettings style, long worldSeed, Level world) {
        List<Run> runs = runs(style, world);
        while (runs.size() > MAX_SHADER_MATERIALS) mergeSmallestAdjacentRun(runs);
        Run fallback = runs.getLast();
        int seedBits = (int) ((worldSeed ^ worldSeed >>> 32) & 31L);
        int metadata = style.pattern().id.hashCode() * 32 + seedBits;
        return metadata << 24 | fallback.rgb();
    }

    public static int[] paletteColors(WallSettings style, Level world) {
        int rolls = style.getTotalRolls();
        int[] colors = new int[rolls];
        for (int roll = 0; roll < rolls; roll++)
            colors[roll] = materialRgb(style.getFromRoll(roll), world);
        return colors;
    }

    private static List<Run> runs(WallSettings style, Level world) {
        List<Run> result = new ArrayList<>();
        int start = 0;
        BlockState previous = style.getFromRoll(0);
        int previousRgb = materialRgb(previous, world);
        int rolls = style.getTotalRolls();
        for (int roll = 1; roll <= rolls; roll++) {
            BlockState current = roll == rolls ? null : style.getFromRoll(roll);
            if (roll < rolls && current.equals(previous)) continue;
            result.add(new Run(start, roll, previousRgb));
            start = roll;
            previous = current;
            if (current != null) previousRgb = materialRgb(current, world);
        }
        return result;
    }

    private static void mergeSmallestAdjacentRun(List<Run> runs) {
        int smallest = 0;
        for (int index = 1; index < runs.size(); index++) {
            if (runs.get(index).length() < runs.get(smallest).length()) smallest = index;
        }
        int neighbour = smallest == 0 ? 1 : smallest == runs.size() - 1 ? smallest - 1 : runs.get(smallest - 1).length() <= runs.get(smallest + 1).length() ? smallest - 1 : smallest + 1;
        int first = Math.min(smallest, neighbour);
        int second = Math.max(smallest, neighbour);
        Run a = runs.get(first), b = runs.get(second);
        int total = a.length() + b.length();
        int rgb = rgb(Math.round((red255(a.rgb()) * a.length() + red255(b.rgb()) * b.length()) / (float) total), Math.round((green255(a.rgb()) * a.length() + green255(b.rgb()) * b.length()) / (float) total), Math.round((blue255(a.rgb()) * a.length() + blue255(b.rgb()) * b.length()) / (float) total));
        runs.set(first, new Run(a.start(), b.end(), rgb));
        runs.remove(second);
    }

    private static int materialRgb(BlockState state, Level world) {
        return RingWallMaterialColors.color(state, world);
    }

    private static int red255(int rgb) {
        return rgb >>> 16 & 255;
    }

    private static int green255(int rgb) {
        return rgb >>> 8 & 255;
    }

    private static int blue255(int rgb) {
        return rgb & 255;
    }

    private static int rgb(int red, int green, int blue) {
        return red << 16 | green << 8 | blue;
    }

    private record Run(int start, int end, int rgb) {
        int length() {
            return end - start;
        }
    }
}
