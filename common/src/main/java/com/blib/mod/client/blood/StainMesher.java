package com.blib.mod.client.blood;

import com.mojang.blaze3d.vertex.BufferBuilder;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;

/**
 * Nov 26 - turns a {@link Stain} into vertices. The sprite is laid on the face's plane and cut, block by block, to the
 * part of each block's top (or side) that is really at that plane and not covered by a full block in front - so blood
 * never hangs over an edge into the air, never shows through a block, and wraps no further than the surface it is on.
 * Each piece is a convex polygon of up to 8 corners, drawn as a fan.
 * <p>
 * The vertex format is the game's NEW_ENTITY, read by BLib's own blood_stain shader: UV1 holds the spread ramp's start
 * (ticks before the build, never positive) and length, Normal holds the spread levels the ramp goes from and to
 * (negative = the sprite doesn't spread) and the wetness.
 * <p>
 * Dec 6 - or, for the game's ordinary cutout material (drawn so a shader pack lights the stains), as a plain entity
 * vertex: no overlay, the face's real normal, and texture coordinates that pick the frame of the plain sheet showing as
 * much of the sprite as has spread (see {@link BloodSprites#plainTexture()}).
 * </p>
 */
final class StainMesher {

    /** Lifted off the surface by this much, on top of the polygon offset, so it never flickers against the block. */
    private static final float LIFT = 0.0015F;

    private static final double PLANE_EPSILON = 0.003;

    private static final int GLOW_LIGHT = 0xF000F0;

    private static final BlockPos.MutableBlockPos POS = new BlockPos.MutableBlockPos();

    private static final BlockPos.MutableBlockPos FRONT = new BlockPos.MutableBlockPos();

    /** Working polygons: up to 12 corners of (s, t, u, v). */
    private static float[] poly = new float[48];

    private static float[] scratch = new float[48];

    /** Dec 6 - set for the stain being written: plain entity vertices, and its face's normal. */
    private static boolean plain;

    private static float normalX;

    private static float normalY;

    private static float normalZ;

    private StainMesher() {}

    /**
     * @return whether any block still holds this stain up; false means the surface under it is gone
     */
    static boolean emit(
        Stain stain,
        BufferBuilder buffer,
        ClientLevel level,
        int originX,
        int originY,
        int originZ,
        float r,
        float g,
        float b,
        float a,
        int rampStart,
        int rampTicks,
        float levelFrom,
        float levelTo,
        float wet,
        boolean standard,
        int frame
    ) {
        var face = stain.face;
        var axis = face.getAxis();
        plain = standard;
        normalX = face.getStepX();
        normalY = face.getStepY();
        normalZ = face.getStepZ();
        var positive = face.getAxisDirection() == Direction.AxisDirection.POSITIVE;
        var sprite = stain.sprite;
        var cs = stain.s();
        var ct = stain.t();
        var plane = stain.n();
        var extent = stain.extent();
        var corners = corners(stain, sprite);

        if (standard) {
            // The same sprite in the frame of the plain sheet that shows this much of it.
            var column = frame % BloodSprites.FRAME_COLUMNS;
            var row = frame / BloodSprites.FRAME_COLUMNS;

            for (var i = 0; i < 4; i++) {
                corners[i * 4 + 2] = (corners[i * 4 + 2] + column) / BloodSprites.FRAME_COLUMNS;
                corners[i * 4 + 3] = (corners[i * 4 + 3] + row) / BloodSprites.FRAME_ROWS;
            }
        }

        var bn = (int) Math.floor(positive ? plane - 0.001 : plane + 0.001);
        var sMin = (int) Math.floor(cs - extent);
        var sMax = (int) Math.floor(cs + extent);
        var tMin = (int) Math.floor(ct - extent);
        var tMax = (int) Math.floor(ct + extent);
        var sAxis = axis == Direction.Axis.X ? Direction.Axis.Z : Direction.Axis.X;
        var tAxis = axis == Direction.Axis.Y ? Direction.Axis.Z : Direction.Axis.Y;
        // The ordinary material shades by the normal itself.
        var shade = standard ? 1.0F : level.getShade(face, true);
        var any = false;

        for (var bs = sMin; bs <= sMax; bs++) {
            for (var bt = tMin; bt <= tMax; bt++) {
                set(POS, axis, bs, bt, bn);
                var state = level.getBlockState(POS);
                var shape = state.getCollisionShape(level, POS);

                if (shape.isEmpty()) {
                    continue;
                }

                var local = plane - bn;
                var faceAt = positive ? shape.max(axis) : shape.min(axis);

                if (Math.abs(faceAt - local) > PLANE_EPSILON) {
                    continue;
                }

                var onBoundary = positive ? local >= 1.0 - PLANE_EPSILON : local <= PLANE_EPSILON;

                if (onBoundary) {
                    FRONT.setWithOffset(POS, face);

                    if (Block.isShapeFullBlock(level.getBlockState(FRONT).getCollisionShape(level, FRONT))) {
                        continue;
                    }
                }

                any = true;
                var minS = (float) (bs + shape.min(sAxis) - cs);
                var maxS = (float) (bs + shape.max(sAxis) - cs);
                var minT = (float) (bt + shape.min(tAxis) - ct);
                var maxT = (float) (bt + shape.max(tAxis) - ct);
                var count = clip(corners, minS, maxS, minT, maxT);

                if (count < 3) {
                    continue;
                }

                int light;

                if (stain.type.glow()) {
                    light = GLOW_LIGHT;
                } else {
                    light = LevelRenderer.getLightColor(level, onBoundary ? FRONT.setWithOffset(POS, face) : POS);
                }

                var liftedN = plane + (positive ? LIFT : -LIFT);
                writeFan(
                    buffer,
                    count,
                    axis,
                    cs - local(axis, originX, originY, originZ, 0),
                    ct - local(axis, originX, originY, originZ, 1),
                    liftedN - local(axis, originX, originY, originZ, 2),
                    r * shade,
                    g * shade,
                    b * shade,
                    a,
                    light,
                    rampStart,
                    rampTicks,
                    levelFrom,
                    levelTo,
                    wet
                );
            }
        }

        return any;
    }

    /** The sprite's four corners as (s, t, u, v), relative to the stain's centre. */
    private static float[] corners(Stain stain, BloodSprites.Sprite sprite) {
        var hu = stain.halfU;
        var hv = stain.halfV;
        var c = stain.cos;
        var s = stain.sin;
        return new float[] {
            -hu * c - hv * s,
            -hu * s + hv * c,
            sprite.u0(),
            sprite.v0(),
            hu * c - hv * s,
            hu * s + hv * c,
            sprite.u1(),
            sprite.v0(),
            hu * c + hv * s,
            hu * s - hv * c,
            sprite.u1(),
            sprite.v1(),
            -hu * c + hv * s,
            -hu * s - hv * c,
            sprite.u0(),
            sprite.v1()
        };
    }

    /** Sutherland-Hodgman: cuts the quad to the rectangle; the result is left in {@link #poly}. */
    private static int clip(float[] corners, float minS, float maxS, float minT, float maxT) {
        System.arraycopy(corners, 0, poly, 0, 16);
        var count = 4;
        count = clipEdge(count, 0, minS, true);
        count = clipEdge(count, 0, maxS, false);
        count = clipEdge(count, 1, minT, true);
        count = clipEdge(count, 1, maxT, false);
        return count;
    }

    private static int clipEdge(int count, int coordinate, float limit, boolean keepAbove) {
        if (count < 3) {
            return count;
        }

        var out = 0;

        for (var i = 0; i < count; i++) {
            var a = i * 4;
            var b = ((i + 1) % count) * 4;
            var va = poly[a + coordinate];
            var vb = poly[b + coordinate];
            var inA = keepAbove ? va >= limit : va <= limit;
            var inB = keepAbove ? vb >= limit : vb <= limit;

            if (inA) {
                out = put(out, a, 0.0F, a);
            }

            if (inA != inB) {
                var t = (limit - va) / (vb - va);
                out = put(out, a, t, b);
            }
        }

        var swap = poly;
        poly = scratch;
        scratch = swap;
        return out;
    }

    /** Writes the corner part way (t) from corner a to corner b into the scratch polygon. */
    private static int put(int out, int a, float t, int b) {
        if (out >= 12) {
            return out;
        }

        var o = out * 4;

        for (var k = 0; k < 4; k++) {
            scratch[o + k] = poly[a + k] + (poly[b + k] - poly[a + k]) * t;
        }

        return out + 1;
    }

    private static void writeFan(
        BufferBuilder buffer,
        int count,
        Direction.Axis axis,
        double s,
        double t,
        double n,
        float r,
        float g,
        float b,
        float a,
        int light,
        int rampStart,
        int rampTicks,
        float levelFrom,
        float levelTo,
        float wet
    ) {
        for (var i = 1; i + 1 < count; i++) {
            vertex(buffer, 0, axis, s, t, n, r, g, b, a, light, rampStart, rampTicks, levelFrom, levelTo, wet);
            vertex(buffer, i, axis, s, t, n, r, g, b, a, light, rampStart, rampTicks, levelFrom, levelTo, wet);
            vertex(buffer, i + 1, axis, s, t, n, r, g, b, a, light, rampStart, rampTicks, levelFrom, levelTo, wet);
            vertex(buffer, i + 1, axis, s, t, n, r, g, b, a, light, rampStart, rampTicks, levelFrom, levelTo, wet);
        }
    }

    private static void vertex(
        BufferBuilder buffer,
        int index,
        Direction.Axis axis,
        double s,
        double t,
        double n,
        float r,
        float g,
        float b,
        float a,
        int light,
        int rampStart,
        int rampTicks,
        float levelFrom,
        float levelTo,
        float wet
    ) {
        var o = index * 4;
        var ps = (float) (s + poly[o]);
        var pt = (float) (t + poly[o + 1]);
        var pn = (float) n;
        float x;
        float y;
        float z;

        switch (axis) {
            case X -> {
                x = pn;
                y = pt;
                z = ps;
            }
            case Y -> {
                x = ps;
                y = pn;
                z = pt;
            }
            default -> {
                x = ps;
                y = pt;
                z = pn;
            }
        }

        if (plain) {
            buffer.addVertex(x, y, z)
                .setColor(r, g, b, 1.0F)
                .setUv(poly[o + 2], poly[o + 3])
                .setOverlay(net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY)
                .setLight(light)
                .setNormal(normalX, normalY, normalZ);
            return;
        }

        buffer.addVertex(x, y, z)
            .setColor(r, g, b, a)
            .setUv(poly[o + 2], poly[o + 3])
            .setUv1(rampStart, rampTicks)
            .setLight(light)
            .setNormal(levelFrom, levelTo, wet);
    }

    private static void set(BlockPos.MutableBlockPos pos, Direction.Axis axis, int s, int t, int n) {
        switch (axis) {
            case X -> pos.set(n, t, s);
            case Y -> pos.set(s, n, t);
            default -> pos.set(s, t, n);
        }
    }

    /** The origin's s (0), t (1) or n (2) coordinate for this axis. */
    private static int local(Direction.Axis axis, int x, int y, int z, int which) {
        return switch (axis) {
            case X -> which == 0 ? z : which == 1 ? y : x;
            case Y -> which == 0 ? x : which == 1 ? z : y;
            default -> which == 0 ? x : which == 1 ? y : z;
        };
    }
}
