package com.blib.mod.common.animation_sync;

import com.just.codec.stream.RecordStreamCodec;
import com.just.codec.stream.StreamCodec;
import com.just.codec.stream.impl.StreamCodecs;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

import com.blib.mod.BLib;

/**
 * Tells a client to play an animation on an item held by an entity. Found by hand, not slot index, so the client gets
 * the same ItemStack object the renderer uses.
 *
 * @param behavior registry name of an {@code AzPlayBehavior} ("loop", "play_once", "hold_on_last_frame")
 */
public record S2CItemAnimationPayload(
    int entityId,
    boolean offhand,
    String trackName,
    String animationName,
    String behavior
) implements CustomPacketPayload {

    public static final ResourceLocation PAYLOAD_ID = BLib.MOD.resources().createLocation("item_animation");

    public static final Type<S2CItemAnimationPayload> TYPE = new Type<>(PAYLOAD_ID);

    public static final StreamCodec<S2CItemAnimationPayload> CODEC = RecordStreamCodec.of(
        StreamCodecs.VAR_INT,
        S2CItemAnimationPayload::entityId,
        StreamCodecs.BOOLEAN,
        S2CItemAnimationPayload::offhand,
        StreamCodecs.STRING_UTF8,
        S2CItemAnimationPayload::trackName,
        StreamCodecs.STRING_UTF8,
        S2CItemAnimationPayload::animationName,
        StreamCodecs.STRING_UTF8,
        S2CItemAnimationPayload::behavior,
        S2CItemAnimationPayload::new
    );

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
