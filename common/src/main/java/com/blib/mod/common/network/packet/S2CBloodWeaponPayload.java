package com.blib.mod.common.network.packet;

import com.just.codec.stream.RecordStreamCodec;
import com.just.codec.stream.StreamCodec;
import com.just.codec.stream.impl.StreamCodecs;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

import com.blib.api.common.codec.v1.BLibCodecs;
import com.blib.mod.BLib;

/**
 * Dec 6 - server to client: the blood already on a holder's weapon, sent when the holder comes into view (or, for a
 * player's own weapon, shortly after they join), so a bloody weapon is still bloody after logging back in.
 *
 * @param born the game time of the last hit that bloodied it
 */
public record S2CBloodWeaponPayload(
    int holder,
    ResourceLocation item,
    ResourceLocation bloodType,
    float coverage,
    long born
) implements CustomPacketPayload {

    public static final ResourceLocation PAYLOAD_ID = BLib.MOD.resources().createLocation("blood_weapon");

    public static final Type<S2CBloodWeaponPayload> TYPE = new Type<>(PAYLOAD_ID);

    public static final StreamCodec<S2CBloodWeaponPayload> CODEC = RecordStreamCodec.of(
        StreamCodecs.VAR_INT,
        S2CBloodWeaponPayload::holder,
        BLibCodecs.Stream.RESOURCE_LOCATION,
        S2CBloodWeaponPayload::item,
        BLibCodecs.Stream.RESOURCE_LOCATION,
        S2CBloodWeaponPayload::bloodType,
        StreamCodecs.FLOAT,
        S2CBloodWeaponPayload::coverage,
        StreamCodecs.LONG,
        S2CBloodWeaponPayload::born,
        S2CBloodWeaponPayload::new
    );

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
