package dev.ringworld.net;

import dev.ringworld.RingWorldMod;
import dev.ringworld.config.RingWorldConfig;
import dev.ringworld.world.RingLayoutFingerprint;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.NonNull;

public record RingConfigPacket(String config, ResourceKey<Level> dimension,
                               long fingerprint, long seed) implements CustomPacketPayload {
    public static final Type<RingConfigPacket> TYPE = new Type<>(RingWorldMod.id("ring_config"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RingConfigPacket> STREAM_CODEC = StreamCodec.composite(ByteBufCodecs.STRING_UTF8, RingConfigPacket::config, ResourceKey.streamCodec(Registries.DIMENSION), RingConfigPacket::dimension, ByteBufCodecs.VAR_LONG, RingConfigPacket::fingerprint, ByteBufCodecs.VAR_LONG, RingConfigPacket::seed, RingConfigPacket::new);

    public RingConfigPacket(RingWorldConfig config, ServerLevel level) {
        this(config.saveToString(), level.dimension(), RingLayoutFingerprint.compute(config, level.getSeed()), level.getSeed());
    }

    @Override
    public @NonNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
