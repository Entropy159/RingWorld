package dev.ringworld.config;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.entropy159.lib.config.PerDimensionConfig;
import dev.ringworld.RingWorldMod;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

public class SavedConfig extends SavedData {
    private static final Codec<SavedConfig> CODEC = RecordCodecBuilder.create(instance -> instance.group(Codec.STRING.fieldOf("data").forGetter(SavedConfig::toData)).apply(instance, SavedConfig::fromData));
    private static final SavedDataType<SavedConfig> TYPE = new SavedDataType<>(RingWorldMod.id("config"), SavedConfig::new, CODEC, null);

    private final RingWorldConfig config;

    private SavedConfig() {
        this(new RingWorldConfig());
        RingWorldMod.LOGGER.warn("Saved config loaded the default config, this may be a bug!");
        Thread.dumpStack();
    }

    private SavedConfig(RingWorldConfig config) {
        this.config = config;
        setDirty();
    }

    public static SavedConfig fromData(String data) {
        return new SavedConfig(RingWorldConfig.loadFromString(RingWorldConfig.class, data));
    }

    public String toData() {
        return config.saveToString();
    }

    public RingWorldConfig getConfig() {
        return config;
    }

    public static SavedConfig get(ServerLevel world) {
        var config = world.getDataStorage().get(TYPE);
        if (config == null) {
            config = new SavedConfig(PerDimensionConfig.get(RingWorldConfig.class, world.dimension()));
            world.getDataStorage().set(TYPE, config);
        }
        return config;
    }
}
