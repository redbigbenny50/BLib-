package com.blib.mod.common.network.packet;

import com.just.codec.stream.RecordStreamCodec;
import com.just.codec.stream.StreamCodec;
import com.just.codec.stream.impl.StreamCodecs;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

import com.blib.mod.BLib;

/**
 * Nov 26 - server to client: a mob was hurt and bleeds. Only sent while the advancedBlood game rule is on, and only to
 * players tracking the mob (and the mob itself, if it is a player). Everything it draws is worked out on the client
 * from this one packet; the server keeps no blood state at all.
 *
 * @param offsetX  where the hit landed, relative to the mob's position
 * @param dirX     which way the blow travelled (normalised)
 * @param category {@link com.blib.mod.common.blood.DamageCategory} ordinal
 * @param attacker the entity id of whoever struck within 8 blocks (by hand, held weapon or shot), or -1 (for weapon
 *                 blood)
 */
public record S2CBloodHitPayload(
    int victim,
    int attacker,
    float offsetX,
    float offsetY,
    float offsetZ,
    float dirX,
    float dirY,
    float dirZ,
    float damage,
    float speed,
    int category,
    boolean fatal,
    int seed
) implements CustomPacketPayload {

    public static final ResourceLocation PAYLOAD_ID = BLib.MOD.resources().createLocation("blood_hit");

    public static final Type<S2CBloodHitPayload> TYPE = new Type<>(PAYLOAD_ID);

    public static final StreamCodec<S2CBloodHitPayload> CODEC = RecordStreamCodec.of(
        StreamCodecs.VAR_INT,
        S2CBloodHitPayload::victim,
        StreamCodecs.INT,
        S2CBloodHitPayload::attacker,
        StreamCodecs.FLOAT,
        S2CBloodHitPayload::offsetX,
        StreamCodecs.FLOAT,
        S2CBloodHitPayload::offsetY,
        StreamCodecs.FLOAT,
        S2CBloodHitPayload::offsetZ,
        StreamCodecs.FLOAT,
        S2CBloodHitPayload::dirX,
        StreamCodecs.FLOAT,
        S2CBloodHitPayload::dirY,
        StreamCodecs.FLOAT,
        S2CBloodHitPayload::dirZ,
        StreamCodecs.FLOAT,
        S2CBloodHitPayload::damage,
        StreamCodecs.FLOAT,
        S2CBloodHitPayload::speed,
        StreamCodecs.VAR_INT,
        S2CBloodHitPayload::category,
        StreamCodecs.BOOLEAN,
        S2CBloodHitPayload::fatal,
        StreamCodecs.INT,
        S2CBloodHitPayload::seed,
        S2CBloodHitPayload::new
    );

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
