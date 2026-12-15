package dev.ringworld.client.render;

import com.mojang.blaze3d.platform.NativeImage;
import dev.ringworld.config.WallSettings;
import dev.ringworld.world.RingGeometry;
import dev.ringworld.world.RingSurfaceLod;
import dev.ringworld.world.RingTerrainAtlas;
import dev.ringworld.world.RingWallPattern;

import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.function.IntUnaryOperator;

/**
 * Worker-only wall colour atlas. Four strips: two inner faces, then two outer faces.
 */
public final class RingWallTexture {
    public record ContentKey(RingGeometry geometry, WallSettings style, long seed, int bottom, int top, int columns,
                             int paletteHash, long terrainHash) {
    }

    /**
     * Only inner industrial motifs depend on Atlas heights at the rims.
     */
    public static ContentKey contentKey(RingTerrainAtlas atlas, WallSettings style, long seed, int bottom, int top, int columns, int[] palette) {
        long terrainHash = 0L;
        return new ContentKey(atlas.geometry(), style, seed, bottom, top, columns, Arrays.hashCode(palette), terrainHash);
    }

    /**
     * Four independent strips; stop before a mip would merge different wall faces.
     */
    static NativeImage[] buildMipmapped(RingTerrainAtlas atlas, WallSettings style, long seed,
                                        int bottom, int top, int columns, int[] palette,
                                        BooleanSupplier cancelled) {
        int rows = 1;
        while (rows < Math.min(512, Math.max(1, top - bottom))) rows <<= 1;
        NativeImage[] levels = new NativeImage[Integer.numberOfTrailingZeros(rows) + 1];
        try {
            for (int level = 0; level < levels.length; level++) {
                levels[level] = new NativeImage(Math.max(1, columns >> level), (rows * 4) >> level, false);
            }
            writeRows(atlas, style, seed, bottom, top, columns, rows, palette, cancelled,
                    (level, y, pixels, start) -> {
                        NativeImage image = levels[level];
                        for (int x = 0; x < image.getWidth(); x++) image.setPixel(x, y, pixels[start + x]);
                    });
            return levels;
        } catch (RuntimeException | Error failure) {
            for (NativeImage image : levels) if (image != null) image.close();
            throw failure;
        }
    }

    /**
     * The row belongs to the builder and remains valid only during the call.
     */
    @FunctionalInterface
    interface RowSink {
        void write(int level, int y, int[] pixels, int start);
    }

    // The north and south strips share their base material. Only the two inner
    // faces have relief, with independent features and sampled ground heights.
    static void writeRows(RingTerrainAtlas atlas, WallSettings style, long seed, int bottom, int top,
                          int columns, int rows, int[] palette, BooleanSupplier cancelled, RowSink sink) {
        if (rows < 1 || Integer.bitCount(rows) != 1 || columns < 1) {
            throw new IllegalArgumentException("positive width and power-of-two strip height required");
        }
        int circumference = atlas.geometry().circumferenceBlocks();
        int height = Math.max(1, top - bottom);
        int[] xs = new int[columns];
        for (int col = 0; col < columns; col++) xs[col] = (int) ((col + 0.5) * circumference / columns);
        int[][] north = rowPairs(columns, rows);
        for (int firstStrip = 0; firstStrip < 4; firstStrip += 2) {
            int depth = firstStrip == 0 ? style.thickness() - 1 : 0;
            var materials = new IntUnaryOperator[columns];
            for (int col = 0; col < columns; col++) {
                int finalCol = col;
                materials[col] = y -> RingWallPattern.materialRoll(style, xs[finalCol], y, bottom, depth, circumference, seed);
            }
            int previousY = bottom - 1;
            for (int row = 0; row < rows; row++) {
                if (cancelled.getAsBoolean())
                    throw new java.util.concurrent.CancellationException("obsolete wall texture");
                int y = bottom + (int) ((row + 0.5) * height / rows);
                int start = (row & 1) * columns;
                if (y == previousY) {
                    System.arraycopy(north[0], columns - start, north[0], start, columns);
                } else {
                    for (int col = 0; col < columns; col++) {
                        int roll = materials[col].applyAsInt(y);
                        int base = 0xFF000000 | palette[roll];
                        north[0][start + col] = base;
                    }
                    previousY = y;
                }
                // Opaque strips use the same box filter. Produce each parent
                // as soon as its second child arrives, without reading back the image.
                for (int level = 0; level < north.length; level++) {
                    int line = row >> level;
                    int offset = (line & 1) * (north[level].length / 2);
                    if (level > 0) {
                        RingSurfaceLod.downsampleOpaquePair(north[level - 1], north[level], offset);
                    }
                    int stripHeight = rows >> level;
                    sink.write(level, firstStrip * stripHeight + line, north[level], offset);
                    sink.write(level, (firstStrip + 1) * stripHeight + line, north[level], offset);
                    if ((line & 1) == 0) break;
                }
            }
        }
    }

    private static int[][] rowPairs(int columns, int rows) {
        int[][] pairs = new int[Integer.numberOfTrailingZeros(rows) + 1][];
        for (int level = 0; level < pairs.length; level++) pairs[level] = new int[2 * Math.max(1, columns >> level)];
        return pairs;
    }
}
