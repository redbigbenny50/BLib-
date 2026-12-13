package com.blib.mod.client.blood;

import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;

import com.blib.api.common.blood.v1.BloodType;

/**
 * One patch of blood lying on a block face: a sprite from {@link BloodSprites} laid flat on the face's plane, turned by
 * an angle and clipped to the blocks it lies over (see {@link StainMesher}).
 * <p>
 * Plane coordinates: every face has an (s, t) pair across it and n along its normal - x/z on floors and ceilings, z/y
 * on east and west walls, x/y on north and south walls. The sprite's u runs along (cos, sin) in (s, t) and its v along
 * (sin, -cos), so with no turn a sprite on a wall stands upright.
 */
public final class Stain {

    public static final byte SPLAT = 0;

    public static final byte POOL = 1;

    public static final byte RUN = 2;

    public static final byte PRINT = 3;

    public final Direction face;

    /** Centre, in world coordinates, on the face's plane. */
    public final double x;

    public final double y;

    public final double z;

    public final float cos;

    public final float sin;

    /** Half the sprite's size in blocks, along u and v. */
    public final float halfU;

    public final float halfV;

    public final BloodSprites.Sprite sprite;

    public final BloodType type;

    public final byte kind;

    public final long born;

    public final long section;

    public float opacity;

    /**
     * How far a pool or run has spread (0..1), ramping from levelFrom at rampStart over rampTicks. -1 = not spreading.
     */
    float levelFrom = -1.0F;

    float levelTo = -1.0F;

    long rampStart;

    int rampTicks;

    /** Fading out: from fadeStart over fadeTicks. 0 = not fading. */
    long fadeStart;

    int fadeTicks;

    /** Drops that have landed on this one - a floor stain that gathers enough becomes a pool. */
    int hits;

    /** For ceiling stains: when the next drop falls. */
    long nextDrip;

    /** An entity whose presence keeps this stain (an acid pool under its acid), or -1. */
    int owner = -1;

    boolean dead;

    public Stain(
        Direction face,
        double x,
        double y,
        double z,
        float angle,
        float halfU,
        float halfV,
        BloodSprites.Sprite sprite,
        BloodType type,
        byte kind,
        long born,
        float opacity
    ) {
        this.face = face;
        this.x = x;
        this.y = y;
        this.z = z;
        this.cos = snap((float) Math.cos(angle));
        this.sin = snap((float) Math.sin(angle));
        this.halfU = halfU;
        this.halfV = halfV;
        this.sprite = sprite;
        this.type = type;
        this.kind = kind;
        this.born = born;
        this.opacity = opacity;
        this.section = SectionPos.asLong(
            SectionPos.blockToSectionCoord(x),
            SectionPos.blockToSectionCoord(y),
            SectionPos.blockToSectionCoord(z)
        );
    }

    private static float snap(float v) {
        if (Math.abs(v) < 1.0E-6F) {
            return 0.0F;
        }

        return Math.abs(Math.abs(v) - 1.0F) < 1.0E-6F ? Math.signum(v) : v;
    }

    public double s() {
        return face.getAxis() == Direction.Axis.X ? z : x;
    }

    public double t() {
        return face.getAxis() == Direction.Axis.Y ? z : y;
    }

    public double n() {
        return switch (face.getAxis()) {
            case X -> x;
            case Y -> y;
            case Z -> z;
        };
    }

    /** How far out the sprite reaches from its centre along s and t. */
    public float extent() {
        return (float) Math.sqrt(halfU * halfU + halfV * halfV);
    }

    public boolean spreads() {
        return levelTo >= 0.0F;
    }

    public float level(long now) {
        if (!spreads()) {
            return 1.0F;
        }

        if (rampTicks == 0) {
            return levelTo;
        }

        // Subtract in long first: game time as a float loses whole ticks on old worlds.
        var t = Math.min(1.0F, Math.max(0.0F, (float) (now - rampStart) / Math.abs(rampTicks)));

        if (rampTicks > 0) {
            t = 1.0F - (1.0F - t) * (1.0F - t);
        }

        return levelFrom + (levelTo - levelFrom) * t;
    }

    /** Spreads to {@code to} over {@code ticks} (negative ticks = steady, positive = easing out). */
    public void spread(float to, int ticks, long now) {
        this.levelFrom = spreads() ? level(now) : 0.0F;
        this.levelTo = Math.max(0.0F, Math.min(1.0F, to));
        this.rampStart = now;
        this.rampTicks = ticks;
    }

    public void fade(long now, int ticks) {
        if (fadeTicks == 0) {
            fadeStart = now;
            fadeTicks = Math.max(1, ticks);
        }
    }

    /** 0 = fresh, 1 = fully dry. */
    public float dryness(long now, int dryTicks) {
        return Math.min(1.0F, Math.max(0.0F, (now - born) / (float) Math.max(1, dryTicks)));
    }
}
