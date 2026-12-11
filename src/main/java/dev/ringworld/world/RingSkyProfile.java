package dev.ringworld.world;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * Server-owned visual presentation of the RingWorld sky and visible light source.
 */
public record RingSkyProfile(Backdrop backdrop, LightSource lightSource, DayCycle dayCycle, int formatVersion) {
    public static final int FORMAT_VERSION = 1;
    public static final RingSkyProfile DEFAULT = new RingSkyProfile(Backdrop.ATMOSPHERE, LightSource.SMALL, DayCycle.CENTRAL, FORMAT_VERSION);

    public static final Codec<RingSkyProfile> CODEC = RecordCodecBuilder.create(instance -> instance.group(Codec.STRING.fieldOf("backdrop").xmap(Backdrop::valueOf, Backdrop::name).forGetter(RingSkyProfile::backdrop), Codec.STRING.fieldOf("lightSource").xmap(LightSource::valueOf, LightSource::name).forGetter(RingSkyProfile::lightSource),
            // Absent in saves from before the orbital day (2026-11-22): central.
            Codec.STRING.optionalFieldOf("dayCycle", DayCycle.CENTRAL.name()).xmap(DayCycle::valueOf, DayCycle::name).forGetter(RingSkyProfile::dayCycle), Codec.INT.fieldOf("format").forGetter(RingSkyProfile::formatVersion)).apply(instance, RingSkyProfile::new));

    public RingSkyProfile {
        if (backdrop == null) throw new IllegalArgumentException("sky backdrop is required");
        if (lightSource == null) throw new IllegalArgumentException("sky light source is required");
        if (dayCycle == null) dayCycle = DayCycle.CENTRAL;
        if (formatVersion != FORMAT_VERSION) {
            throw new IllegalArgumentException("unsupported sky profile format " + formatVersion);
        }
    }

    public enum Backdrop {
        ATMOSPHERE("Atmosphere"), NIGHT("Night"), VOID("Void");

        private final String label;

        Backdrop(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public Backdrop next() {
            Backdrop[] values = values();
            return values[(ordinal() + 1) % values.length];
        }
    }

    public enum LightSource {
        SMALL("Small", 3.0F), LARGE("Large", 15.0F),
        /**
         * Vanilla's own sun quad (half-width 30, about 9 degrees across).
         */
        VANILLA("Vanilla", 30.0F), NONE("None", 0.0F);

        private final String label;
        private final float halfWidth;

        LightSource(String label, float halfWidth) {
            this.label = label;
            this.halfWidth = halfWidth;
        }

        public String label() {
            return label;
        }

        public float halfWidth() {
            return halfWidth;
        }

        public LightSource next() {
            LightSource[] values = values();
            return values[(ordinal() + 1) % values.length];
        }
    }

    /**
     * Pre-orbital form: central day cycle.
     */
    public RingSkyProfile(Backdrop backdrop, LightSource lightSource, int formatVersion) {
        this(backdrop, lightSource, DayCycle.CENTRAL, formatVersion);
    }

    /**
     * How day and night happen (experiment, 2026-11-22).
     * <ul>
     *   <li>CENTRAL: the original design. A fixed star at the ring's centre, straight overhead
     *       everywhere; day and night are a global dimming driven by the world clock.</li>
     *   <li>ORBITAL: the star is far away, {@link RingOrbitalDay#TILT_DEGREES} out of the ring's
     *       plane, and the ring's spin (one turn per Minecraft day) makes the day. Local time
     *       depends on longitude, the sun rises and sets, and half the ring is in night.</li>
     * </ul>
     */
    public enum DayCycle {
        CENTRAL("Central"), ORBITAL("Orbital");

        private final String label;

        DayCycle(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public DayCycle next() {
            DayCycle[] values = values();
            return values[(ordinal() + 1) % values.length];
        }
    }

    public RingSkyProfile withBackdrop(Backdrop value) {
        return new RingSkyProfile(value, lightSource, dayCycle, FORMAT_VERSION);
    }

    public RingSkyProfile withLightSource(LightSource value) {
        return new RingSkyProfile(backdrop, value, dayCycle, FORMAT_VERSION);
    }

    public RingSkyProfile withDayCycle(DayCycle value) {
        return new RingSkyProfile(backdrop, lightSource, value, FORMAT_VERSION);
    }
}
