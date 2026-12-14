package dev.ringworld.client.config;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.entropy159.lib.client.config.ClientConfig;
import dev.ringworld.RingWorldMod;
import dev.ringworld.world.RingGeometry;
import dev.ringworld.world.RingLodQuality;
import dev.ringworld.world.RingRenderProfile;

public class RingWorldClientConfig extends ClientConfig {
    private int cloudHeightOffset = 48;
    private RingLodQuality atlasQuality = RingLodQuality.HIGH;

    @Override
    public String getFileName() {
        return RingWorldMod.MOD_ID + "-client";
    }

    public int cloudHeightOffset() {
        return cloudHeightOffset;
    }

    public RingLodQuality atlasQuality() {
        return atlasQuality;
    }

    public RingRenderProfile renderProfile(RingGeometry geometry, double distance) {
        return atlasQuality().profile(geometry, distance, RenderSystem.getDevice().getDeviceInfo().limits().maxTextureSize());
    }

    public static RingWorldClientConfig get() {
        return get(RingWorldClientConfig.class);
    }
}
