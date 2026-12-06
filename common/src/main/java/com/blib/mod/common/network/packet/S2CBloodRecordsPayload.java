package com.blib.mod.common.network.packet;

import com.just.codec.stream.RecordStreamCodec;
import com.just.codec.stream.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

import java.util.List;

import com.blib.mod.BLib;
import com.blib.mod.common.blood.BloodRecord;

/**
 * Dec 6 - server to client: blood that was spilled near here while this player was not there to see it (they had logged
 * out, were elsewhere, or had only just arrived). The client lays the stains down at once, at their real age.
 */
public record S2CBloodRecordsPayload(
    List<BloodRecord> records
) implements CustomPacketPayload {

    public static final ResourceLocation PAYLOAD_ID = BLib.MOD.resources().createLocation("blood_records");

    public static final Type<S2CBloodRecordsPayload> TYPE = new Type<>(PAYLOAD_ID);

    public static final StreamCodec<S2CBloodRecordsPayload> CODEC = RecordStreamCodec.of(
        BloodRecord.CODEC.asList(),
        S2CBloodRecordsPayload::records,
        S2CBloodRecordsPayload::new
    );

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
