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
 * Nov 26 - server to client: a mob was hurt and bleeds. Only sent while the advancedBlood game rule is on, and only to
 * players tracking the mob (and the mob itself, if it is a player). Everything it draws is worked out on the client.
 * <p>
 * Dec 6 - what happened now travels as a {@link BloodRecord}, the same note the server keeps, so a hit seen live and
 * one shown again later draw from the same numbers.
 * </p>
 *
 * @param victim   the hurt entity's id (for its wound, the hurt vignette and the weapon that struck)
 * @param attacker the entity id of whoever struck from close by (by hand, held weapon or shot), or -1
 */
public record S2CBloodHitPayload(
    int victim,
    int attacker,
    BloodRecord record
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
        S2CBloodHitPayload::new
    );

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
