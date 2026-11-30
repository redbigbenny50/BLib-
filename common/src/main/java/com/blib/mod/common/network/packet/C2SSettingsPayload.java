package com.blib.mod.common.network.packet;

import com.just.codec.stream.RecordStreamCodec;
import com.just.codec.stream.StreamCodec;
import com.just.codec.stream.impl.StreamCodecs;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

import com.blib.mod.BLib;

/**
 * Nov 30 - client to server: change one server setting ({@code key} not empty), or ask for the values again (empty
 * {@code key}: the screen was opened from the mod list while in a world).
 */
public record C2SSettingsPayload(
    String key,
    String value
) implements CustomPacketPayload {

    public static final ResourceLocation PAYLOAD_ID = BLib.MOD.resources().createLocation("settings_change");

    public static final Type<C2SSettingsPayload> TYPE = new Type<>(PAYLOAD_ID);

    public static final StreamCodec<C2SSettingsPayload> CODEC = RecordStreamCodec.of(
        StreamCodecs.STRING_UTF8,
        C2SSettingsPayload::key,
        StreamCodecs.STRING_UTF8,
        C2SSettingsPayload::value,
        C2SSettingsPayload::new
    );

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
