package com.blib.mod.common.blood;

import com.just.codec.stream.RecordStreamCodec;
import com.just.codec.stream.StreamCodec;
import com.just.codec.stream.impl.StreamCodecs;
import net.minecraft.resources.ResourceLocation;

import com.blib.api.common.codec.v1.BLibCodecs;

/**
 * Dec 6 - one thing that drew blood, kept by the server so every player sees the same blood and still sees it after
 * leaving and coming back. [stated] "everyone should have been able to see the blood before and still see it on relog".
 * <p>
 * The server does not work out stains: it keeps this small note of what happened (where the blow landed, which way it
 * went, how hard, what bled) and each player's game turns it into the same spray and stains, at once for a hit seen
 * live and instantly, at its real age, for one that happened while the player was away.
 * </p>
 *
 * @param id     unique per record on this server; 0 = never stored (a dry body's chips)
 * @param time   the level's game time when it happened
 * @param type   the blood type's id
 * @param x      where the blow landed (a hit), or where the drop fell from (a drip)
 * @param vx     where the victim stood (its feet)
 * @param dirX   which way the blow travelled (normalised)
 * @param packed {@link DamageCategory} ordinal in bits 0-2, {@link #FATAL}, {@link #CHUNKS}, and the kind in bits 5-6
 * @param width  the victim's width in blocks
 */
public record BloodRecord(
    long id,
    long time,
    ResourceLocation type,
    double x,
    double y,
    double z,
    double vx,
    double vy,
    double vz,
    float dirX,
    float dirY,
    float dirZ,
    float damage,
    int packed,
    int seed,
    float width
) {

    public static final int FATAL = 1 << 3;

    /** The body was torn apart: an explosion or a very heavy blow killed it. */
    public static final int CHUNKS = 1 << 4;

    public static final int KIND_HIT = 0;

    /** A drop let go by a wounded mob as it moved - its trail. */
    public static final int KIND_DRIP = 1;

    public static final StreamCodec<BloodRecord> CODEC = RecordStreamCodec.of(
        StreamCodecs.LONG,
        BloodRecord::id,
        StreamCodecs.LONG,
        BloodRecord::time,
        BLibCodecs.Stream.RESOURCE_LOCATION,
        BloodRecord::type,
        StreamCodecs.DOUBLE,
        BloodRecord::x,
        StreamCodecs.DOUBLE,
        BloodRecord::y,
        StreamCodecs.DOUBLE,
        BloodRecord::z,
        StreamCodecs.DOUBLE,
        BloodRecord::vx,
        StreamCodecs.DOUBLE,
        BloodRecord::vy,
        StreamCodecs.DOUBLE,
        BloodRecord::vz,
        StreamCodecs.FLOAT,
        BloodRecord::dirX,
        StreamCodecs.FLOAT,
        BloodRecord::dirY,
        StreamCodecs.FLOAT,
        BloodRecord::dirZ,
        StreamCodecs.FLOAT,
        BloodRecord::damage,
        StreamCodecs.VAR_INT,
        BloodRecord::packed,
        StreamCodecs.INT,
        BloodRecord::seed,
        StreamCodecs.FLOAT,
        BloodRecord::width,
        BloodRecord::new
    );

    public static int pack(DamageCategory category, boolean fatal, boolean chunks, int kind) {
        return category.ordinal() & 7 | (fatal ? FATAL : 0) | (chunks ? CHUNKS : 0) | (kind & 3) << 5;
    }

    public DamageCategory category() {
        return DamageCategory.byId(packed & 7);
    }

    public boolean fatal() {
        return (packed & FATAL) != 0;
    }

    public boolean chunks() {
        return (packed & CHUNKS) != 0;
    }

    public int kind() {
        return packed >> 5 & 3;
    }
}
