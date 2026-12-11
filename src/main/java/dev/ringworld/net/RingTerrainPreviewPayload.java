package dev.ringworld.net;

import dev.ringworld.RingWorldMod;
import dev.ringworld.world.RingTerrainPreview;
import dev.ringworld.world.RingTerrainPreviewStage;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.jspecify.annotations.NonNull;

/**
 * One coarse seed-derived map used only while real Atlas cells are incomplete.
 */
public record RingTerrainPreviewPayload(long worldHash, RingTerrainPreviewStage stage, byte[] data) implements CustomPacketPayload {
    public static final Type<RingTerrainPreviewPayload> TYPE = new Type<>(RingWorldMod.id("terrain_preview_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RingTerrainPreviewPayload> CODEC = StreamCodec.composite(ByteBufCodecs.LONG, RingTerrainPreviewPayload::worldHash, RingTerrainPreviewStage.STREAM_CODEC, RingTerrainPreviewPayload::stage, ByteBufCodecs.byteArray(RingTerrainPreview.MAX_COMPRESSED_BYTES), RingTerrainPreviewPayload::data, RingTerrainPreviewPayload::new);

    @Override
    public @NonNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
