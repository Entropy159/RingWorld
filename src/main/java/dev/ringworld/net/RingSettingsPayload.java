package dev.ringworld.net;

import dev.ringworld.RingWorldMod;
import dev.ringworld.world.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.NonNull;

/**
 * Complete immutable layout sent before the client renders a ring world.
 */
public record RingSettingsPayload(ResourceKey<Level> dimension, int width, int circumference, long seed, int wallHeight, int surfaceReferenceY,
                                  int terrainNoiseMapping, RingWallStyle wallStyle, RingSkyProfile skyProfile,
                                  RingWorldGenerationSettings generationSettings, int formatVersion,
                                  long fingerprint) implements CustomPacketPayload {
    /**
     * Source-compatible constructor for tests and pre-format-5 default layouts.
     */
    public RingSettingsPayload(ResourceKey<Level> dimension, int width, int circumference, long seed, int wallHeight, int surfaceReferenceY, int terrainNoiseMapping, RingWallStyle wallStyle, RingSkyProfile skyProfile, int formatVersion, long fingerprint) {
        this(dimension, width, circumference, seed, wallHeight, surfaceReferenceY, terrainNoiseMapping, wallStyle, skyProfile, RingWorldGenerationSettings.DEFAULT, formatVersion, fingerprint);
    }

    /**
     * The channel name is versioned whenever its byte layout changes. Reusing
     * the old identifier makes an old codec consume its known prefix and then
     * crash on the unread fields before either side can explain the mismatch.
     * v9 keeps the v8 layout: it marks a behaviour both sides must share, the
     * ring axis player motion scaling, so a client and server that disagree
     * on it refuse to connect instead of rubber-banding every airborne move.
     */
    public static final Type<RingSettingsPayload> TYPE = new Type<>(RingWorldMod.id("settings_v9"));
    private static final StreamCodec<RegistryFriendlyByteBuf, RingWallStyle> WALL_STYLE_CODEC = StreamCodec.ofMember((style, buffer) -> {
        buffer.writeVarInt(style.thicknessBlocks());
        buffer.writeUtf(style.palette().name());
        buffer.writeUtf(style.pattern().name());
        buffer.writeVarInt(style.decayPercent());
        buffer.writeVarInt(style.formatVersion());
    }, buffer -> new RingWallStyle(buffer.readVarInt(), RingWallStyle.Palette.valueOf(buffer.readUtf()), RingWallStyle.Pattern.valueOf(buffer.readUtf()), buffer.readVarInt(), buffer.readVarInt()));
    private static final StreamCodec<RegistryFriendlyByteBuf, RingSkyProfile> SKY_PROFILE_CODEC = StreamCodec.ofMember((profile, buffer) -> {
        buffer.writeUtf(profile.backdrop().name());
        buffer.writeUtf(profile.lightSource().name());
        buffer.writeUtf(profile.dayCycle().name());
        buffer.writeVarInt(profile.formatVersion());
    }, buffer -> new RingSkyProfile(RingSkyProfile.Backdrop.valueOf(buffer.readUtf()), RingSkyProfile.LightSource.valueOf(buffer.readUtf()), RingSkyProfile.DayCycle.valueOf(buffer.readUtf()), buffer.readVarInt()));
    private static final StreamCodec<RegistryFriendlyByteBuf, RingWorldGenerationSettings> GENERATION_SETTINGS_CODEC = StreamCodec.ofMember((settings, buffer) -> {
        buffer.writeUtf(settings.atlasFidelity().name());
        buffer.writeUtf(settings.layout().name());
        buffer.writeBoolean(settings.continuousRiver());
        buffer.writeUtf(settings.structureAbundance().name());
        buffer.writeVarInt(settings.formatVersion());
    }, buffer -> new RingWorldGenerationSettings(RingAtlasFidelity.valueOf(buffer.readUtf()), RingWorldLayout.valueOf(buffer.readUtf()), buffer.readBoolean(), dev.ringworld.world.RingStructureAbundance.valueOf(buffer.readUtf()), buffer.readVarInt()));
    public static final StreamCodec<RegistryFriendlyByteBuf, RingSettingsPayload> CODEC = StreamCodec.composite(ResourceKey.streamCodec(Registries.DIMENSION), RingSettingsPayload::dimension, ByteBufCodecs.VAR_INT, RingSettingsPayload::width, ByteBufCodecs.VAR_INT, RingSettingsPayload::circumference, ByteBufCodecs.LONG, RingSettingsPayload::seed, ByteBufCodecs.VAR_INT, RingSettingsPayload::wallHeight, ByteBufCodecs.VAR_INT, RingSettingsPayload::surfaceReferenceY, ByteBufCodecs.VAR_INT, RingSettingsPayload::terrainNoiseMapping, WALL_STYLE_CODEC, RingSettingsPayload::wallStyle, SKY_PROFILE_CODEC, RingSettingsPayload::skyProfile, GENERATION_SETTINGS_CODEC, RingSettingsPayload::generationSettings, ByteBufCodecs.VAR_INT, RingSettingsPayload::formatVersion, ByteBufCodecs.LONG, RingSettingsPayload::fingerprint, RingSettingsPayload::new);

    @Override
    public @NonNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
