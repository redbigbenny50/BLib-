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
 * Client to server: ask the server to mirror the selected entity ids into the GOAP debug tracker. An empty list clears
 * tracking for this player.
 */
public record C2SGOAPTrackPayload(List<Integer> entityIds) implements CustomPacketPayload {

    public static final ResourceLocation PAYLOAD_ID = BLib.MOD.resources().createLocation("goap_track");

    public static final Type<C2SGOAPTrackPayload> TYPE = new Type<>(PAYLOAD_ID);

    /** The most entities one player may track at once. */
    public static final int MAX_ENTITIES = 64;

    public static final StreamCodec<C2SGOAPTrackPayload> CODEC = RecordStreamCodec.of(
        new BoundedIntList(),
        C2SGOAPTrackPayload::entityIds,
        C2SGOAPTrackPayload::new
    );

    /**
     * The id list, with its length checked before anything is made. The plain list codec trusts the count it
     * reads and sizes a list from it, so a modified client could ask the server for a list billions long.
     */
    private static final class BoundedIntList implements StreamCodec<List<Integer>> {

        @Override
        public <T> List<Integer> decode(com.just.codec.stream.schema.StreamCodecSchema<T> schema, T input) {
            var count = StreamCodecs.VAR_INT.decode(schema, input);

            if (count < 0 || count > MAX_ENTITIES) {
                throw new io.netty.handler.codec.DecoderException("Too many GOAP track ids: " + count);
            }

            var ids = new java.util.ArrayList<Integer>(count);

            for (var i = 0; i < count; i++) {
                ids.add(StreamCodecs.INT.decode(schema, input));
            }

            return ids;
        }

        @Override
        public <T> void encode(com.just.codec.stream.schema.StreamCodecSchema<T> schema, T output, List<Integer> ids) {
            var count = Math.min(ids.size(), MAX_ENTITIES);
            StreamCodecs.VAR_INT.encode(schema, output, count);

            for (var i = 0; i < count; i++) {
                StreamCodecs.INT.encode(schema, output, ids.get(i));
            }
        }
    }

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
