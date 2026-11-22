package com.blib.api.client.animation.v1.pose.ik;

import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import com.blib.api.client.animation.v1.pose.AzBoneChain;

/**
 * Nov 20 - A LIMB THAT KEEPS ITS SHAPE: IK for an arm or a leg of any number of segments, made for planted feet
 * (AzPlantedFeet).
 * <p>
 * <b>Why not CCD.</b> [tester clips, Nov 15: "the procedural climbing ... its wonky"] Planted feet solved every limb
 * with {@link AzIkSolvers#ccd}, which turns each bone in turn to point the tip at its target and knows nothing about
 * what a leg looks like. Measured on the drone's three-part leg with the foot held still on flat ground while the walk
 * clip played on: the knee and the hock wandered 0.4 to 0.7 of a block, and both joints opened to 172-180 degrees - a
 * straight pole. The same foot solved here: 0.03 to 0.10 (the hip's own bob is 0.09), joints between 106 and 142.
 * </p>
 * <p>
 * <b>How it works.</b> The limb starts from the shape the MODEL gives it - every bending joint at its bind rotation -
 * hung from wherever the playing clip has put the hip or shoulder. Then:
 * </p>
 * <ol>
 * <li>Every bending joint is opened or closed by the same share of the way to straight (or to folded), until the limb
 * is exactly as long as the distance from its root to the target. A knee and a hock therefore share the bend, and each
 * keeps bending the way the model bends it.</li>
 * <li>The root bone is turned so the tip lies on the target.</li>
 * <li>The limb is rolled about the root-to-target line so its first bending joint lies toward a pole point - where the
 * caller says the knee or elbow belongs.</li>
 * </ol>
 * <p>
 * The answer depends only on the root's position, the target and the pole, so a limb whose foot is held still stays
 * still however the clip swings the bones it replaces.
 * </p>
 * <p>
 * <b>Never a pole.</b> A joint is opened at most {@link #MAX_STRAIGHTEN} of the way from its bind angle to straight. A
 * target further off than that is pointed at, not reached - see {@link #maxReach()}, which callers use to let go of a
 * foothold before the limb would have to stretch to it.
 * </p>
 * <p>
 * <b>A bending joint</b> is one with a real segment on both sides. A bone whose pivot sits on its parent's (the drone's
 * shoulder and bicep, 0.009 of a block apart) is carried rigidly, at the clip's rotation.
 * </p>
 * <p>
 * Use: once per chain, {@link #of}; every frame, load the chain with the clip's rotations, {@link #prepare}, then
 * {@link #solve}. The chain may be longer than the limb (an end bone - a hand or a foot - after the last limb bone);
 * {@link #orient} sets such a bone's attitude.
 * </p>
 */
public final class AzLimbIk {

    /** The most a joint is opened: this share of the way from its bind angle to dead straight. */
    public static final float MAX_STRAIGHTEN = 0.8f;

    /** The most a joint is closed: down to this share of its bind angle. */
    public static final float MIN_FOLD = 0.2f;

    /** Segments shorter than this (blocks) do not make a joint: the two bones are one. */
    private static final float MIN_SEGMENT = 0.03f;

    private static final int SEARCH_STEPS = 14;

    private final int bones;

    private final float tipX;

    private final float tipY;

    private final float tipZ;

    private final boolean[] flex;

    private final int firstFlex;

    /** The limb at its reference shape this frame: each joint, then the tip; model space, blocks. */
    private final float[] reference;

    private final float[] work;

    private float maxReach;

    private float minReach;

    private final Vector3f a = new Vector3f();

    private final Vector3f b = new Vector3f();

    private final Vector3f c = new Vector3f();

    private final Vector3f t = new Vector3f();

    private AzLimbIk(int bones, float tipX, float tipY, float tipZ, boolean[] flex, int firstFlex) {
        this.bones = bones;
        this.tipX = tipX;
        this.tipY = tipY;
        this.tipZ = tipZ;
        this.flex = flex;
        this.firstFlex = firstFlex;
        this.reference = new float[(bones + 1) * 3];
        this.work = new float[(bones + 1) * 3];
    }

    /**
     * Reads a limb off a chain.
     *
     * @param chain the chain, root bone first; its first {@code bones} bones are the limb
     * @param bones how many of the chain's bones make the limb (the chain may go on: a hand, a foot)
     * @param tipX  the tip's offset from the last limb bone's pivot, Blockbench pixels
     * @param tipY  the tip's offset from the last limb bone's pivot, Blockbench pixels
     * @param tipZ  the tip's offset from the last limb bone's pivot, Blockbench pixels
     * @return the limb, or null if {@code bones} is not between 1 and the chain's size
     */
    public static @Nullable AzLimbIk of(AzBoneChain chain, int bones, float tipX, float tipY, float tipZ) {
        if (bones < 1 || bones > chain.size()) {
            return null;
        }

        // Which joints bend: a segment's length does not depend on how the chain is posed, so any pose will do.
        var points = new float[(bones + 1) * 3];
        var scratch = new Vector3f();

        for (var k = 0; k < bones; k++) {
            put(points, k, chain.joint(k, scratch));
        }

        put(points, bones, chain.pointOnBone(bones - 1, tipX, tipY, tipZ, scratch));

        var flex = new boolean[bones];
        var firstFlex = -1;

        for (var j = 1; j < bones; j++) {
            flex[j] = distance(points, j - 1, j) > MIN_SEGMENT && distance(points, j, j + 1) > MIN_SEGMENT;

            if (flex[j] && firstFlex < 0) {
                firstFlex = j;
            }
        }

        return new AzLimbIk(bones, tipX, tipY, tipZ, flex, firstFlex);
    }

    /** {@return how many of the chain's bones make the limb} */
    public int bones() {
        return bones;
    }

    /** {@return the index of the first joint that bends (the knee, the elbow), or -1 if the limb is rigid} */
    public int firstFlex() {
        return firstFlex;
    }

    /**
     * Where the limb's tip is, for the chain as it is posed now.
     *
     * @param chain the chain
     * @param dest  receives the tip, model space, blocks
     * @return {@code dest}
     */
    public Vector3f tip(AzBoneChain chain, Vector3f dest) {
        return chain.pointOnBone(bones - 1, tipX, tipY, tipZ, dest);
    }

    /**
     * Puts the limb at its reference shape - every bending joint at its bind rotation, every other bone as the chain
     * has it - and measures it. Call once a frame, after loading the chain with the clip's rotations and before
     * {@link #solve}.
     *
     * @param chain the chain
     */
    public void prepare(AzBoneChain chain) {
        for (var j = 1; j < bones; j++) {
            if (flex[j]) {
                var bind = chain.bone(j).bindRotation();
                chain.setRotation(j, bind.x(), bind.y(), bind.z());
            }
        }

        for (var k = 0; k < bones; k++) {
            put(reference, k, chain.joint(k, t));
        }

        put(reference, bones, tip(chain, t));
        maxReach = length(MAX_STRAIGHTEN);
        minReach = length(-1.0f);
    }

    /**
     * {@return the furthest the tip can be from the root without a joint opening past {@link #MAX_STRAIGHTEN}; model
     * space, blocks} Valid after {@link #prepare}.
     */
    public float maxReach() {
        return maxReach;
    }

    /** {@return the nearest the tip can be brought to the root; model space, blocks} Valid after {@link #prepare}. */
    public float minReach() {
        return minReach;
    }

    /**
     * Solves the limb on to a target. The chain must be as {@link #prepare} left it.
     *
     * @param chain  the chain; only its working rotations change - the caller applies them
     * @param target where the tip should be; model space, blocks
     * @param pole   where the first bending joint belongs (it is brought as near as the limb's shape allows), or null
     *               to leave the limb's roll as the root bone's own turn leaves it
     */
    public void solve(AzBoneChain chain, Vector3fc target, @Nullable Vector3fc pole) {
        var dx = target.x() - reference[0];
        var dy = target.y() - reference[1];
        var dz = target.z() - reference[2];
        var wanted = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        float share;

        if (firstFlex < 0) {
            share = 0.0f;
        } else if (wanted >= maxReach) {
            share = MAX_STRAIGHTEN;
        } else if (wanted <= minReach) {
            share = -1.0f;
        } else {
            // The limb's length grows steadily as its joints open, so halving finds the share that fits.
            var low = -1.0f;
            var high = MAX_STRAIGHTEN;

            for (var i = 0; i < SEARCH_STEPS; i++) {
                var middle = (low + high) * 0.5f;

                if (length(middle) < wanted) {
                    low = middle;
                } else {
                    high = middle;
                }
            }

            share = (low + high) * 0.5f;
        }

        // 1. Open or close every bending joint by that share, root-most first.
        for (var j = 1; j < bones; j++) {
            if (!flex[j]) {
                continue;
            }

            chain.joint(j - 1, a);
            chain.joint(j, b);

            if (j + 1 < bones) {
                chain.joint(j + 1, c);
            } else {
                tip(chain, c);
            }

            var ux = a.x - b.x;
            var uy = a.y - b.y;
            var uz = a.z - b.z;
            var vx = c.x - b.x;
            var vy = c.y - b.y;
            var vz = c.z - b.z;
            var ul = (float) Math.sqrt(ux * ux + uy * uy + uz * uz);
            var vl = (float) Math.sqrt(vx * vx + vy * vy + vz * vz);

            if (ul < 1.0E-5f || vl < 1.0E-5f) {
                continue;
            }

            var nx = uy * vz - uz * vy;
            var ny = uz * vx - ux * vz;
            var nz = ux * vy - uy * vx;
            var nl = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);

            if (nl < 1.0E-6f) {
                // A joint drawn dead straight: bend it about the X axis of the bone above, as a hinge would.
                chain.directionOnBone(j - 1, 1.0f, 0.0f, 0.0f, t);
                nx = t.x;
                ny = t.y;
                nz = t.z;
                nl = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);

                if (nl < 1.0E-6f) {
                    continue;
                }
            }

            var angle = (float) Math.acos(clamp((ux * vx + uy * vy + uz * vz) / (ul * vl), -1.0f, 1.0f));
            chain.rotateAround(j, nx / nl, ny / nl, nz / nl, bent(angle, share) - angle);
        }

        // 2. Turn the root so the tip lies on the target (or points at it, out of reach).
        chain.aim(0, tip(chain, c), target, 1.0f);

        // 3. Roll about the root-to-target line so the first bending joint lies toward the pole.
        if (pole == null || firstFlex < 0) {
            return;
        }

        chain.joint(0, a);
        chain.joint(firstFlex, b);
        var kx = target.x() - a.x;
        var ky = target.y() - a.y;
        var kz = target.z() - a.z;
        var kl = (float) Math.sqrt(kx * kx + ky * ky + kz * kz);

        if (kl < 1.0E-5f) {
            return;
        }

        kx /= kl;
        ky /= kl;
        kz /= kl;

        var bx = b.x - a.x;
        var by = b.y - a.y;
        var bz = b.z - a.z;
        var along = bx * kx + by * ky + bz * kz;
        bx -= kx * along;
        by -= ky * along;
        bz -= kz * along;
        var px = pole.x() - a.x;
        var py = pole.y() - a.y;
        var pz = pole.z() - a.z;
        along = px * kx + py * ky + pz * kz;
        px -= kx * along;
        py -= ky * along;
        pz -= kz * along;

        // A joint on the line itself, or a pole on it: there is no "toward" to roll to.
        if (bx * bx + by * by + bz * bz < 1.0E-6f || px * px + py * py + pz * pz < 1.0E-6f) {
            return;
        }

        var cx = by * pz - bz * py;
        var cy = bz * px - bx * pz;
        var cz = bx * py - by * px;
        var roll = (float) Math.atan2(cx * kx + cy * ky + cz * kz, bx * px + by * py + bz * pz);

        if (Math.abs(roll) > 1.0E-5f) {
            chain.rotateAround(0, kx, ky, kz, roll);
        }
    }

    /**
     * Turns one bone of a chain to a given attitude: its own Y axis along {@code up} and its own Z axis as near
     * {@code back} as that allows. For the bone after a limb - a foot kept flat on the ground, a palm kept on a wall -
     * whatever the limb above it has been solved to.
     *
     * @param chain the chain
     * @param index the bone's index in the chain
     * @param up    the direction its Y axis should point; model space, need not be unit length
     * @param back  the direction its Z axis should point; model space, need not be unit length
     */
    public void orient(AzBoneChain chain, int index, Vector3fc up, Vector3fc back) {
        var upLength = up.length();

        if (upLength < 1.0E-5f) {
            return;
        }

        var ux = up.x() / upLength;
        var uy = up.y() / upLength;
        var uz = up.z() / upLength;

        chain.joint(index, a);
        chain.directionOnBone(index, 0.0f, 1.0f, 0.0f, t);
        b.set(a.x + t.x, a.y + t.y, a.z + t.z);
        c.set(a.x + ux, a.y + uy, a.z + uz);
        chain.aim(index, b, c, 1.0f);

        chain.directionOnBone(index, 0.0f, 0.0f, 1.0f, t);
        var along = t.x * ux + t.y * uy + t.z * uz;
        var fx = t.x - ux * along;
        var fy = t.y - uy * along;
        var fz = t.z - uz * along;
        along = back.x() * ux + back.y() * uy + back.z() * uz;
        var gx = back.x() - ux * along;
        var gy = back.y() - uy * along;
        var gz = back.z() - uz * along;

        if (fx * fx + fy * fy + fz * fz < 1.0E-8f || gx * gx + gy * gy + gz * gz < 1.0E-8f) {
            return;
        }

        var cx = fy * gz - fz * gy;
        var cy = fz * gx - fx * gz;
        var cz = fx * gy - fy * gx;
        var turn = (float) Math.atan2(cx * ux + cy * uy + cz * uz, fx * gx + fy * gy + fz * gz);

        if (Math.abs(turn) > 1.0E-5f) {
            chain.rotateAround(index, ux, uy, uz, turn);
        }
    }

    /** {@return the angle a joint drawn at {@code angle} is given for this share of opening (or, negative, closing)} */
    private static float bent(float angle, float share) {
        return share >= 0.0f
            ? angle + share * ((float) Math.PI - angle)
            : angle * (1.0f + share * (1.0f - MIN_FOLD));
    }

    /** {@return the root-to-tip distance with every bending joint opened or closed by {@code share}} */
    private float length(float share) {
        System.arraycopy(reference, 0, work, 0, reference.length);

        for (var j = 1; j < bones; j++) {
            if (!flex[j]) {
                continue;
            }

            var o = j * 3;
            var ux = work[o - 3] - work[o];
            var uy = work[o - 2] - work[o + 1];
            var uz = work[o - 1] - work[o + 2];
            var vx = work[o + 3] - work[o];
            var vy = work[o + 4] - work[o + 1];
            var vz = work[o + 5] - work[o + 2];
            var ul = (float) Math.sqrt(ux * ux + uy * uy + uz * uz);
            var vl = (float) Math.sqrt(vx * vx + vy * vy + vz * vz);

            if (ul < 1.0E-5f || vl < 1.0E-5f) {
                continue;
            }

            var nx = uy * vz - uz * vy;
            var ny = uz * vx - ux * vz;
            var nz = ux * vy - uy * vx;
            var nl = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);

            if (nl < 1.0E-6f) {
                // Dead straight: any axis square to the limb gives the same length.
                if (Math.abs(ux) < 0.9f * ul) {
                    nx = 0.0f;
                    ny = uz;
                    nz = -uy;
                } else {
                    nx = -uz;
                    ny = 0.0f;
                    nz = ux;
                }

                nl = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            }

            nx /= nl;
            ny /= nl;
            nz /= nl;

            var angle = (float) Math.acos(clamp((ux * vx + uy * vy + uz * vz) / (ul * vl), -1.0f, 1.0f));
            var turn = bent(angle, share) - angle;
            var cos = (float) Math.cos(turn);
            var sin = (float) Math.sin(turn);

            // Every point past the joint turns about it (Rodrigues).
            for (var k = j + 1; k <= bones; k++) {
                var p = k * 3;
                var x = work[p] - work[o];
                var y = work[p + 1] - work[o + 1];
                var z = work[p + 2] - work[o + 2];
                var dot = (nx * x + ny * y + nz * z) * (1.0f - cos);
                work[p] = work[o] + x * cos + (ny * z - nz * y) * sin + nx * dot;
                work[p + 1] = work[o + 1] + y * cos + (nz * x - nx * z) * sin + ny * dot;
                work[p + 2] = work[o + 2] + z * cos + (nx * y - ny * x) * sin + nz * dot;
            }
        }

        var tip = bones * 3;
        var dx = work[tip] - work[0];
        var dy = work[tip + 1] - work[1];
        var dz = work[tip + 2] - work[2];
        return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static void put(float[] points, int index, Vector3f value) {
        points[index * 3] = value.x;
        points[index * 3 + 1] = value.y;
        points[index * 3 + 2] = value.z;
    }

    private static float distance(float[] points, int from, int to) {
        var dx = points[to * 3] - points[from * 3];
        var dy = points[to * 3 + 1] - points[from * 3 + 1];
        var dz = points[to * 3 + 2] - points[from * 3 + 2];
        return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static float clamp(float value, float min, float max) {
        return value < min ? min : Math.min(value, max);
    }
}
