package dev.ringworld.world.atlas;

import com.mojang.serialization.Codec;

/**
 * Legacy serialized fidelity IDs; production Atlas sampling is fixed at one block.
 */
public enum RingAtlasFidelity {
    PERFORMANCE("Performance", 16, 2048, 512, 16), BALANCED("Balanced", 8, 4096, 1024, 8), HIGH("High", 4, 8192, 1024, 4), VERY_HIGH("Very high", 2, 16384, 1024, 4), FULL("Full", 1, 32768, 2048, 1);

    public static final Codec<RingAtlasFidelity> CODEC = Codec.STRING.xmap(RingAtlasFidelity::valueOf, RingAtlasFidelity::name);

    private final String label;
    private final int sampleStepBlocks;
    private final int maxTextureColumns;
    private final int maxTextureRows;
    private final int meshStepBlocks;

    RingAtlasFidelity(String label, int sampleStepBlocks, int maxTextureColumns, int maxTextureRows, int meshStepBlocks) {
        this.label = label;
        this.sampleStepBlocks = sampleStepBlocks;
        this.maxTextureColumns = maxTextureColumns;
        this.maxTextureRows = maxTextureRows;
        this.meshStepBlocks = meshStepBlocks;
    }

    public String label() {
        return label;
    }

    public int sampleStepBlocks() {
        return sampleStepBlocks;
    }

    public int maxTextureColumns() {
        return maxTextureColumns;
    }

    public int maxTextureRows() {
        return maxTextureRows;
    }

    public int meshStepBlocks() {
        return meshStepBlocks;
    }

    public RingAtlasFidelity next() {
        RingAtlasFidelity[] values = values();
        return values[(ordinal() + 1) % values.length];
    }

    public static RingAtlasFidelity forSampleStep(int sampleStepBlocks) {
        for (RingAtlasFidelity value : values()) {
            if (value.sampleStepBlocks == sampleStepBlocks) return value;
        }
        throw new IllegalArgumentException("unsupported RingWorld Atlas sample step " + sampleStepBlocks);
    }
}
