package dev.ringworld.client.config;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.entropy159.lib.client.config.ClientConfig;
import dev.ringworld.RingWorldMod;
import dev.ringworld.world.RingGeometry;
import dev.ringworld.world.RingLodQuality;
import dev.ringworld.world.RingRenderProfile;

@SuppressWarnings({"FieldMayBeFinal", "FieldCanBeLocal"})
public class RingWorldClientConfig extends ClientConfig {
    private int cloudHeightOffset = 48;
    private int cloudFade = 16;
    private RingLodQuality atlasQuality = RingLodQuality.HIGH;
    private boolean enableAtlas = true;
    private boolean atlasSeedOnly = false;
    private int distortionChunks = 3;

    @Override
    public String getFileName() {
        return RingWorldMod.MOD_ID + "-client";
    }

    public int cloudHeightOffset() {
        return cloudHeightOffset;
    }

    public int cloudFade() {
        return cloudFade;
    }

    public RingLodQuality atlasQuality() {
        return atlasQuality;
    }

    public RingRenderProfile renderProfile(RingGeometry geometry, double distance) {
        return atlasQuality().profile(geometry, distance, RenderSystem.getDevice().getDeviceInfo().limits().maxTextureSize());
    }

    public boolean enableAtlas() {
        return enableAtlas;
    }

    public boolean atlasSeedOnly() {
        return atlasSeedOnly;
    }

    public boolean fullAtlas() {
        return enableAtlas() && !atlasSeedOnly();
    }

    public int distortionChunks() {
        return distortionChunks;
    }

    public static RingWorldClientConfig get() {
        return get(RingWorldClientConfig.class);
    }
}
