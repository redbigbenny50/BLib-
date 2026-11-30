package com.blib.mod.common.network.packet;

import com.just.codec.stream.RecordStreamCodec;
import com.just.codec.stream.StreamCodec;
import com.just.codec.stream.impl.StreamCodecs;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import com.blib.api.common.blood.v1.BloodType;
import com.blib.api.common.codec.v1.BLibCodecs;
import com.blib.mod.BLib;

/**
 * Nov 26 - server to client: every blood type the server's data packs define, plus whether the advancedBlood game rule
 * is on. Sent when a player joins, after a data-pack reload, and whenever the rule changes. Game rules are not sent to
 * players by the game itself, which is why this carries it.
 */
public record S2CBloodTypesSyncPayload(
    boolean enabled,
    List<Entry> types
) implements CustomPacketPayload {

    public static final ResourceLocation PAYLOAD_ID = BLib.MOD.resources().createLocation("blood_types_sync");

    public static final Type<S2CBloodTypesSyncPayload> TYPE = new Type<>(PAYLOAD_ID);

    public record Entry(
        ResourceLocation id,
        int color,
        int dried,
        float amount,
        int flags,
        String particle,
        int drySeconds,
        int priority,
        List<String> entities
    ) {

        public static final StreamCodec<Entry> CODEC = RecordStreamCodec.of(
            BLibCodecs.Stream.RESOURCE_LOCATION,
            Entry::id,
            StreamCodecs.INT,
            Entry::color,
            StreamCodecs.INT,
            Entry::dried,
            StreamCodecs.FLOAT,
            Entry::amount,
            StreamCodecs.VAR_INT,
            Entry::flags,
            StreamCodecs.STRING_UTF8,
            Entry::particle,
            StreamCodecs.VAR_INT,
            Entry::drySeconds,
            StreamCodecs.INT,
            Entry::priority,
            StreamCodecs.STRING_UTF8.asList(),
            Entry::entities,
            Entry::new
        );

        static Entry of(BloodType type) {
            return new Entry(
                type.id(),
                type.color(),
                type.dried(),
                type.amount(),
                type.flags(),
                type.particle() == null ? "" : type.particle().toString(),
                type.drySeconds(),
                type.priority(),
                type.entities()
            );
        }

        public BloodType toType() {
            return BloodType.fromFlags(
                id,
                color,
                dried,
                amount,
                flags,
                particle.isEmpty() ? null : ResourceLocation.tryParse(particle),
                drySeconds,
                priority,
                List.copyOf(entities)
            );
        }
    }

    public static final StreamCodec<S2CBloodTypesSyncPayload> CODEC = RecordStreamCodec.of(
        StreamCodecs.BOOLEAN,
        S2CBloodTypesSyncPayload::enabled,
        Entry.CODEC.asList(),
        S2CBloodTypesSyncPayload::types,
        S2CBloodTypesSyncPayload::new
    );

    public static S2CBloodTypesSyncPayload of(boolean enabled, Collection<BloodType> types) {
        var entries = new ArrayList<Entry>(types.size());

        for (var type : types) {
            entries.add(Entry.of(type));
        }

        return new S2CBloodTypesSyncPayload(enabled, entries);
    }

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
