package dev.ringworld.net;

import dev.ringworld.RingWorldMod;
import dev.ringworld.world.RingSkyProfile;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.jspecify.annotations.NonNull;

/**
 * Live server-authoritative sky presentation update; terrain identity is unchanged.
 */
public record RingSkyProfilePayload(String backdrop, String lightSource, String dayCycle,
                                    int formatVersion) implements CustomPacketPayload {
    public static final Type<RingSkyProfilePayload> TYPE = new Type<>(RingWorldMod.id("sky_profile_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RingSkyProfilePayload> CODEC = StreamCodec.composite(ByteBufCodecs.STRING_UTF8, RingSkyProfilePayload::backdrop, ByteBufCodecs.STRING_UTF8, RingSkyProfilePayload::lightSource, ByteBufCodecs.STRING_UTF8, RingSkyProfilePayload::dayCycle, ByteBufCodecs.VAR_INT, RingSkyProfilePayload::formatVersion, RingSkyProfilePayload::new);

    public static RingSkyProfilePayload from(RingSkyProfile profile) {
        return new RingSkyProfilePayload(profile.backdrop().name(), profile.lightSource().name(), profile.dayCycle().name(), profile.formatVersion());
    }

    public RingSkyProfile profile() {
        return new RingSkyProfile(RingSkyProfile.Backdrop.valueOf(backdrop), RingSkyProfile.LightSource.valueOf(lightSource), RingSkyProfile.DayCycle.valueOf(dayCycle), formatVersion);
    }

    @Override
    public @NonNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
