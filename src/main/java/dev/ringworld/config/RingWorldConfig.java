package dev.ringworld.config;

import dev.entropy159.lib.config.Config;
import dev.entropy159.lib.config.SyncedPerDimensionConfig;
import dev.ringworld.RingWorldMod;
import dev.ringworld.api.RingWorldApi;
import dev.ringworld.config.adapters.WallPatternAdapter;
import dev.ringworld.net.RingConfigPacket;
import dev.ringworld.server.atlas.RingTerrainAtlasServer;
import dev.ringworld.world.RingGeometry;
import dev.ringworld.world.wall.RingWallPattern;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

@SuppressWarnings({"FieldMayBeFinal", "FieldCanBeLocal"})
public class RingWorldConfig extends SyncedPerDimensionConfig {
    private int width = 512;
    private int circumference = 32768;
    private WallSettings wallSettings = WallSettings.DEFAULT;
    private SkySettings skySettings = SkySettings.DEFAULT;
    private boolean pregenAtlas = true;
    private boolean allowBuildingOutside = true;

    public RingWorldConfig() {
    }

    public RingWorldConfig(int width, int circumference, WallSettings wallSettings, SkySettings skySettings, boolean pregenAtlas, boolean allowBuildingOutside) {
        this.width = width;
        this.circumference = circumference;
        this.wallSettings = wallSettings;
        this.skySettings = skySettings;
        this.pregenAtlas = pregenAtlas;
        this.allowBuildingOutside = allowBuildingOutside;
    }

    @Override
    public String getFileName() {
        return RingWorldMod.MOD_ID;
    }

    @Override
    public void sync(ServerPlayer player) {
        ServerPlayNetworking.send(player, new RingConfigPacket(this, player.level()));
        RingTerrainAtlasServer.sendMetadata(player);
    }

    public RingGeometry geometry() {
        return new RingGeometry(width, circumference);
    }

    public int width() {
        return width;
    }

    public int circumference() {
        return circumference;
    }

    public WallSettings wallSettings() {
        return wallSettings;
    }

    public SkySettings skySettings() {
        return skySettings;
    }

    public boolean pregenAtlas() {
        return pregenAtlas;
    }

    public boolean allowBuildingOutside() {
        return allowBuildingOutside;
    }

    public static RingWorldConfig get(ServerLevel world) {
        if (!RingWorldApi.isRingWorld(world)) {
            return null;
        }
        return SavedConfig.get(world).getConfig();
    }

    static {
        Config.addTypeAdapter(RingWallPattern.class, new WallPatternAdapter());
    }
}
