package com.blib.mod.common.network.packet;

import com.just.codec.stream.RecordStreamCodec;
import com.just.codec.stream.StreamCodec;
import com.just.codec.stream.impl.StreamCodecs;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

import com.blib.mod.BLib;
import com.blib.mod.common.blood.BloodRecord;

/**
 * Server to client: a mob was hurt and bleeds. Sent only while the advancedBlood game rule is on, to players tracking
 * the mob. The hit travels as a {@link BloodRecord}, so a live hit and a replayed one draw from the same numbers.
 *
 * @param victim   the hurt entity's id
 * @param attacker the entity id of whoever struck from close by, or -1
 * @param offHand  whether the attacker struck with the off hand, so its blood goes on the off-hand weapon
 */
public record S2CBloodHitPayload(
    int victim,
    int attacker,
    BloodRecord record,
    boolean offHand
) implements CustomPacketPayload {

    public static final ResourceLocation PAYLOAD_ID = BLib.MOD.resources().createLocation("blood_hit");

    public static final Type<S2CBloodHitPayload> TYPE = new Type<>(PAYLOAD_ID);

    public static final StreamCodec<S2CBloodHitPayload> CODEC = RecordStreamCodec.of(
        StreamCodecs.VAR_INT,
        S2CBloodHitPayload::victim,
        StreamCodecs.INT,
        S2CBloodHitPayload::attacker,
        BloodRecord.CODEC,
        S2CBloodHitPayload::record,
        StreamCodecs.BOOLEAN,
        S2CBloodHitPayload::offHand,
        S2CBloodHitPayload::new
    );

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
