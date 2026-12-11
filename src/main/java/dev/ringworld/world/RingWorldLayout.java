package dev.ringworld.world;

import com.mojang.serialization.Codec;

/**
 * Immutable macro terrain layout for one RingWorld Overworld.
 */
public enum RingWorldLayout {
    VANILLA("Vanilla"), ARCHIPELAGO("Archipelago");

    public static final Codec<RingWorldLayout> CODEC = Codec.STRING.xmap(RingWorldLayout::valueOf, RingWorldLayout::name);

    private final String label;

    RingWorldLayout(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public RingWorldLayout next() {
        RingWorldLayout[] values = values();
        return values[(ordinal() + 1) % values.length];
    }
}
