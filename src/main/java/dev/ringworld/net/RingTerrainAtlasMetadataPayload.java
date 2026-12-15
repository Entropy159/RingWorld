package dev.ringworld.net;

import dev.ringworld.RingWorldMod;
import dev.ringworld.world.RingGeometry;
import dev.ringworld.world.RingTerrainAtlas;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.NonNull;

/**
 * Describes the tiled, world-specific distant terrain cache.
 */
public record RingTerrainAtlasMetadataPayload(ResourceKey<Level> dimension, long worldHash, int sampleStep, int columns, int rows, int tileSize,
                                              int presentCells, boolean complete, long revision,
                                              long contentFingerprint) implements CustomPacketPayload {
    public static final Type<RingTerrainAtlasMetadataPayload> TYPE = new Type<>(RingWorldMod.id("terrain_atlas_metadata_v5"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RingTerrainAtlasMetadataPayload> CODEC = StreamCodec.composite(ResourceKey.streamCodec(Registries.DIMENSION), RingTerrainAtlasMetadataPayload::dimension, ByteBufCodecs.LONG, RingTerrainAtlasMetadataPayload::worldHash, ByteBufCodecs.VAR_INT, RingTerrainAtlasMetadataPayload::sampleStep, ByteBufCodecs.VAR_INT, RingTerrainAtlasMetadataPayload::columns, ByteBufCodecs.VAR_INT, RingTerrainAtlasMetadataPayload::rows, ByteBufCodecs.VAR_INT, RingTerrainAtlasMetadataPayload::tileSize, ByteBufCodecs.VAR_INT, RingTerrainAtlasMetadataPayload::presentCells, ByteBufCodecs.BOOL, RingTerrainAtlasMetadataPayload::complete, ByteBufCodecs.VAR_LONG, RingTerrainAtlasMetadataPayload::revision, ByteBufCodecs.LONG, RingTerrainAtlasMetadataPayload::contentFingerprint, RingTerrainAtlasMetadataPayload::new);

    public boolean matches(RingGeometry geometry) {
        if (tileSize != RingTerrainAtlas.TILE_SIZE || revision < 0
                || !RingTerrainAtlas.matchesGrid(geometry, sampleStep, columns, rows)) return false;
        int total = columns * rows;
        return presentCells >= 0 && presentCells <= total && complete == (presentCells == total);
    }

    @Override
    public @NonNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
