package com.blib.mod.common.network.packet;

import com.just.codec.stream.RecordStreamCodec;
import com.just.codec.stream.StreamCodec;
import com.just.codec.stream.impl.StreamCodecs;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

import java.util.List;

import com.blib.mod.BLib;

/**
 * Nov 30 - server to client: every server setting's value for the settings screen, and the changes waiting for a
 * restart. {@code open} opens the screen on {@code module}; otherwise an open screen just takes the new values.
 * {@code message} is shown under the rows when a change was refused (empty when it was not).
 */
public record S2CSettingsPayload(
    String module,
    boolean open,
    boolean canEdit,
    List<String> keys,
    List<String> values,
    List<String> pendingKeys,
    List<String> pendingValues,
    String message
) implements CustomPacketPayload {

    public static final ResourceLocation PAYLOAD_ID = BLib.MOD.resources().createLocation("settings");

    public static final Type<S2CSettingsPayload> TYPE = new Type<>(PAYLOAD_ID);

    public static final StreamCodec<S2CSettingsPayload> CODEC = RecordStreamCodec.of(
        StreamCodecs.STRING_UTF8,
        S2CSettingsPayload::module,
        StreamCodecs.BOOLEAN,
        S2CSettingsPayload::open,
        StreamCodecs.BOOLEAN,
        S2CSettingsPayload::canEdit,
        StreamCodecs.STRING_UTF8.asList(),
        S2CSettingsPayload::keys,
        StreamCodecs.STRING_UTF8.asList(),
        S2CSettingsPayload::values,
        StreamCodecs.STRING_UTF8.asList(),
        S2CSettingsPayload::pendingKeys,
        StreamCodecs.STRING_UTF8.asList(),
        S2CSettingsPayload::pendingValues,
        StreamCodecs.STRING_UTF8,
        S2CSettingsPayload::message,
        S2CSettingsPayload::new
    );

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
