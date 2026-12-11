package dev.ringworld.net;

import dev.ringworld.RingWorldMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.jspecify.annotations.NonNull;

/**
 * Lets a client reuse a complete atlas cached by world hash.
 */
public record RingTerrainAtlasRequestPayload(long worldHash, long revision, boolean cacheComplete,
                                             long contentFingerprint) implements CustomPacketPayload {
    public static final Type<RingTerrainAtlasRequestPayload> TYPE = new Type<>(RingWorldMod.id("terrain_atlas_request_v3"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RingTerrainAtlasRequestPayload> CODEC = StreamCodec.composite(ByteBufCodecs.LONG, RingTerrainAtlasRequestPayload::worldHash, ByteBufCodecs.VAR_LONG, RingTerrainAtlasRequestPayload::revision, ByteBufCodecs.BOOL, RingTerrainAtlasRequestPayload::cacheComplete, ByteBufCodecs.LONG, RingTerrainAtlasRequestPayload::contentFingerprint, RingTerrainAtlasRequestPayload::new);

    @Override
    public @NonNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
