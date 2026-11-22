package com.blib.api.client.animation.v1.pose.ik;

import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.ArrayList;
import java.util.function.Function;

import com.blib.api.client.animation.v1.pose.AzBoneChain;
import com.blib.api.client.animation.v1.pose.AzPoseBone;
import com.blib.api.client.animation.v1.pose.AzPoseContext;
import com.blib.api.client.model.v1.AzBone;

/**
 * Nov 20 - THE END OF A PLANTED LIMB: the hand or foot bone after the limb, with its fingers, toes and claws. Made for
 * planted feet (AzPlantedFeet), with {@link AzLimbIk}.
 * <p>
 * [tester clips, Nov 20, after the limb solver went in] "the hands ... mostly phasing into the block they climb, making
 * it look like they're ascending mostly with their arms instead of appearing to grip onto the actual block". Measured
 * on the drone: the limb was planted by ONE point - the palm point, a little way down the forearm - put on the face of
 * the block. The hand hangs past that point, angled 19 degrees into the wall as the crawl clip carries it, and the
 * finger claws past the hand: their tips were 0.20 to 0.24 of a block INSIDE the wall. And the fingers and toes still
 * played the clip on a limb that was standing still - the walk clip curls two toes through 80 degrees a stride.
 * </p>
 * <p>
 * Two things this does, both from the model itself, with nothing to set per mob:
 * </p>
 * <ul>
 * <li><b>Holds the digits still.</b> Every bone below the end bone keeps the rotation the clip gives it while its limb
 * is the one on the ground ({@link #sample}), and is written back that way while the limb is planted
 * ({@link #write}).</li>
 * <li><b>Says how low the whole thing reaches.</b> {@link #lowest} runs over the real corners of every cube of the last
 * limb bone, the end bone and everything below it - as posed - and answers the lowest point along a direction. The
 * caller raises (or lowers) the limb until that point is ON the surface: the claws grip the face, and nothing is in the
 * block.</li>
 * </ul>
 * <p>
 * (later the same day) [stated, after testing that] "now it might be a bit too high can we lower it a bit more so the
 * claws dig in a bit but dont completely swallow the hand". So {@link #lowest} also keeps two answers apart: the lowest
 * point of the TIPS - the bones at the very ends, the claws ({@link #lowestOfTips}) - and of everything else
 * ({@link #lowestOfRest}). The caller lets the tips sink a set bite into the surface and holds the rest at it.
 * </p>
 * <p>
 * Cost: the drone's hand is 17 cubes, 136 corners, once a frame per planted limb.
 * </p>
 */
public final class AzLimbEnd {

    private static final float PIXEL = 1 / 16f;

    /** Bones below the end bone are followed this deep (finger, finger end, claw...). */
    private static final int MAX_DEPTH = 4;

    private final int endIndex;

    /** Every bone below the end bone, each parent before its children. */
    private final AzBone[] bones;

    /** For each of {@link #bones}: the index of its parent in that array, or -1 if its parent is the end bone. */
    private final int[] parents;

    private final AzPoseBone[] handles;

    /** For each of {@link #bones}: whether it is a tip - a bone with nothing below it (a claw, a toe). */
    private final boolean[] tips;

    private float lowestTips = Float.MAX_VALUE;

    private float lowestRest = Float.MAX_VALUE;

    /** Three per bone: the rotation held (the clip's, while the limb is the one on the ground). */
    private final float[] held;

    /** Three per bone: the rotation written this frame. */
    private final float[] used;

    /** Nine per bone, and three: where each bone is this frame (see {@link #lowest}). */
    private final float[] linear;

    private final float[] joint;

    private final float[] endLinear = new float[9];

    private final float[] matrix = new float[9];

    private boolean hasHeld;

    private final Vector3f a = new Vector3f();

    private final Vector3f b = new Vector3f();

    private AzLimbEnd(int endIndex, AzBone[] bones, int[] parents, AzPoseBone[] handles) {
        this.endIndex = endIndex;
        this.bones = bones;
        this.parents = parents;
        this.handles = handles;
        this.tips = new boolean[bones.length];

        for (var i = 0; i < bones.length; i++) {
            tips[i] = true;
        }

        for (var parent : parents) {
            if (parent >= 0) {
                tips[parent] = false;
            }
        }

        this.held = new float[bones.length * 3];
        this.used = new float[bones.length * 3];
        this.linear = new float[bones.length * 9];
        this.joint = new float[bones.length * 3];
    }

    /**
     * Reads the end of a limb off a chain.
     *
     * @param pose     the running modifier's pose context
     * @param chain    the chain; the bone at {@code endIndex} is the hand or foot
     * @param endIndex the end bone's index in the chain
     * @return the end
     */
    public static AzLimbEnd of(AzPoseContext<?> pose, AzBoneChain chain, int endIndex) {
        return of(pose::bone, chain, endIndex);
    }

    static AzLimbEnd of(Function<String, AzPoseBone> lookup, AzBoneChain chain, int endIndex) {
        var bones = new ArrayList<AzBone>();
        var parents = new ArrayList<Integer>();
        var end = chain.bone(endIndex).bone();

        if (end != null) {
            collect(end, -1, 1, bones, parents);
        }

        var handles = new AzPoseBone[bones.size()];
        var parentIndexes = new int[bones.size()];

        for (var i = 0; i < handles.length; i++) {
            handles[i] = lookup.apply(bones.get(i).getName());
            parentIndexes[i] = parents.get(i);
        }

        return new AzLimbEnd(endIndex, bones.toArray(new AzBone[0]), parentIndexes, handles);
    }

    private static void collect(AzBone bone, int index, int depth, ArrayList<AzBone> bones, ArrayList<Integer> parents) {
        if (depth > MAX_DEPTH) {
            return;
        }

        for (var child : bone.getChildBones()) {
            bones.add(child);
            parents.add(index);
            collect(child, bones.size() - 1, depth + 1, bones, parents);
        }
    }

    /**
     * Takes this frame's reading of the digits. Call once a frame, before {@link #write}.
     *
     * @param stance  whether, in the clip, this limb is the one on the ground this frame
     * @param ease    how far the held rotations move toward the clip's this frame (0 to 1), while in stance
     * @param restart true when the modifier is starting again: the held rotations start from the clip's if the limb is
     *                in stance, and from the model's own (bind) rotations if it is caught mid-swing
     */
    public void sample(boolean stance, float ease, boolean restart) {
        for (var i = 0; i < handles.length; i++) {
            var o = i * 3;

            if (restart || !hasHeld) {
                var from = stance ? handles[i].animatedRotation() : handles[i].bindRotation();
                held[o] = from.x();
                held[o + 1] = from.y();
                held[o + 2] = from.z();
            } else if (stance) {
                var clip = handles[i].animatedRotation();
                held[o] += (clip.x() - held[o]) * ease;
                held[o + 1] += (clip.y() - held[o + 1]) * ease;
                held[o + 2] += (clip.z() - held[o + 2]) * ease;
            }
        }

        hasHeld = true;
    }

    /**
     * Writes the digits: held as {@link #sample} has them at {@code grip} 1, as the clip has them at 0.
     *
     * @param grip how firmly the limb holds a surface, 0 to 1
     */
    public void write(float grip) {
        for (var i = 0; i < handles.length; i++) {
            var o = i * 3;
            var clip = handles[i].animatedRotation();
            used[o] = clip.x() + (held[o] - clip.x()) * grip;
            used[o + 1] = clip.y() + (held[o + 1] - clip.y()) * grip;
            used[o + 2] = clip.z() + (held[o + 2] - clip.z()) * grip;
            handles[i].setRotation(used[o], used[o + 1], used[o + 2]);
        }
    }

    /**
     * {@return the lowest point, along a direction, of the limb's end as it is posed now} Over every corner of every
     * cube of the chain bones from {@code fromIndex} to the end bone, and of every bone below the end bone at the
     * rotations {@link #write} last gave them. Model space, blocks: the smallest dot product with {@code up}.
     *
     * @param chain     the chain, solved
     * @param fromIndex the first chain bone to include (the last limb bone: the forearm, the ankle)
     * @param up        the direction "low" is measured against; model space, unit length
     */
    public float lowest(AzBoneChain chain, int fromIndex, Vector3fc up) {
        var lowest = Float.MAX_VALUE;
        lowestTips = Float.MAX_VALUE;
        lowestRest = Float.MAX_VALUE;

        // The chain's own bones: the chain knows where they are.
        for (var k = Math.max(0, fromIndex); k <= endIndex; k++) {
            var bone = chain.bone(k).bone();

            if (bone == null) {
                continue;
            }

            var pivotX = bone.getPivotX() * PIXEL;
            var pivotY = bone.getPivotY() * PIXEL;
            var pivotZ = bone.getPivotZ() * PIXEL;

            for (var cube : bone.getCubes()) {
                var bounds = cube.bounds();
                var transform = cube.transform();

                for (var corner = 0; corner < 8; corner++) {
                    a.set(
                        bounds.centerX() + ((corner & 1) == 0 ? -bounds.extentX() : bounds.extentX()),
                        bounds.centerY() + ((corner & 2) == 0 ? -bounds.extentY() : bounds.extentY()),
                        bounds.centerZ() + ((corner & 4) == 0 ? -bounds.extentZ() : bounds.extentZ())
                    );

                    if (!transform.identity()) {
                        transform.pose().transformPosition(a);
                    }

                    // pointOnBone takes Blockbench pixels from the pivot, X the Blockbench way round.
                    chain.pointOnBone(k, -(a.x - pivotX) * 16f, (a.y - pivotY) * 16f, (a.z - pivotZ) * 16f, b);
                    lowest = Math.min(lowest, b.x * up.x() + b.y * up.y() + b.z * up.z());
                }
            }
        }

        // The limb's own last bone and the end bone are never tips.
        lowestRest = lowest;

        if (bones.length == 0) {
            return lowest;
        }

        // The bones below the end bone: placed from the end bone's own frame, each from its parent.
        var end = chain.bone(endIndex).bone();

        if (end == null) {
            return lowest;
        }

        chain.directionOnBone(endIndex, -1.0f, 0.0f, 0.0f, a);
        endLinear[0] = a.x;
        endLinear[3] = a.y;
        endLinear[6] = a.z;
        chain.directionOnBone(endIndex, 0.0f, 1.0f, 0.0f, a);
        endLinear[1] = a.x;
        endLinear[4] = a.y;
        endLinear[7] = a.z;
        chain.directionOnBone(endIndex, 0.0f, 0.0f, 1.0f, a);
        endLinear[2] = a.x;
        endLinear[5] = a.y;
        endLinear[8] = a.z;
        chain.joint(endIndex, b);
        var endX = b.x;
        var endY = b.y;
        var endZ = b.z;

        for (var i = 0; i < bones.length; i++) {
            var bone = bones[i];
            var parent = parents[i];
            var parentBone = parent < 0 ? end : bones[parent];
            var parentLinear = parent < 0 ? endLinear : linear;
            var p = parent < 0 ? 0 : parent * 9;
            var parentX = parent < 0 ? endX : joint[parent * 3];
            var parentY = parent < 0 ? endY : joint[parent * 3 + 1];
            var parentZ = parent < 0 ? endZ : joint[parent * 3 + 2];

            // Where this bone's pivot is: its own pivot (plus any animated shift) seen from its parent's pivot.
            var pivotX = bone.getPivotX() * PIXEL;
            var pivotY = bone.getPivotY() * PIXEL;
            var pivotZ = bone.getPivotZ() * PIXEL;
            var tx = -bone.getPosX() * PIXEL + pivotX - parentBone.getPivotX() * PIXEL;
            var ty = bone.getPosY() * PIXEL + pivotY - parentBone.getPivotY() * PIXEL;
            var tz = bone.getPosZ() * PIXEL + pivotZ - parentBone.getPivotZ() * PIXEL;
            var o = i * 3;
            joint[o] = parentX + parentLinear[p] * tx + parentLinear[p + 1] * ty + parentLinear[p + 2] * tz;
            joint[o + 1] = parentY + parentLinear[p + 3] * tx + parentLinear[p + 4] * ty + parentLinear[p + 5] * tz;
            joint[o + 2] = parentZ + parentLinear[p + 6] * tx + parentLinear[p + 7] * ty + parentLinear[p + 8] * tz;

            // ... and which way it is turned: its parent's turn, then its own (Z, then Y, then X - the renderer's
            // order).
            eulerZYX(used[o], used[o + 1], used[o + 2], matrix);
            var m = i * 9;

            for (var row = 0; row < 3; row++) {
                for (var column = 0; column < 3; column++) {
                    linear[m + row * 3 + column] = parentLinear[p + row * 3] * matrix[column]
                        + parentLinear[p + row * 3 + 1] * matrix[3 + column]
                        + parentLinear[p + row * 3 + 2] * matrix[6 + column];
                }
            }

            for (var cube : bone.getCubes()) {
                var bounds = cube.bounds();
                var transform = cube.transform();

                for (var corner = 0; corner < 8; corner++) {
                    a.set(
                        bounds.centerX() + ((corner & 1) == 0 ? -bounds.extentX() : bounds.extentX()),
                        bounds.centerY() + ((corner & 2) == 0 ? -bounds.extentY() : bounds.extentY()),
                        bounds.centerZ() + ((corner & 4) == 0 ? -bounds.extentZ() : bounds.extentZ())
                    );

                    if (!transform.identity()) {
                        transform.pose().transformPosition(a);
                    }

                    var dx = a.x - pivotX;
                    var dy = a.y - pivotY;
                    var dz = a.z - pivotZ;
                    var x = joint[o] + linear[m] * dx + linear[m + 1] * dy + linear[m + 2] * dz;
                    var y = joint[o + 1] + linear[m + 3] * dx + linear[m + 4] * dy + linear[m + 5] * dz;
                    var z = joint[o + 2] + linear[m + 6] * dx + linear[m + 7] * dy + linear[m + 8] * dz;
                    var height = x * up.x() + y * up.y() + z * up.z();
                    lowest = Math.min(lowest, height);

                    if (tips[i]) {
                        lowestTips = Math.min(lowestTips, height);
                    } else {
                        lowestRest = Math.min(lowestRest, height);
                    }
                }
            }
        }

        return lowest;
    }

    /**
     * {@return the lowest point of the tips alone - the bones with nothing below them: the claws, the toes} As the last
     * {@link #lowest} call found it; {@code Float.MAX_VALUE} if the end bone has no bones below it.
     */
    public float lowestOfTips() {
        return lowestTips;
    }

    /** {@return the lowest point of everything but the tips} As the last {@link #lowest} call found it. */
    public float lowestOfRest() {
        return lowestRest;
    }

    /** Rz(z) * Ry(y) * Rx(x), the order the renderer applies bone rotations in (as AzBoneChain). */
    private static void eulerZYX(float x, float y, float z, float[] m) {
        var cx = (float) Math.cos(x);
        var sx = (float) Math.sin(x);
        var cy = (float) Math.cos(y);
        var sy = (float) Math.sin(y);
        var cz = (float) Math.cos(z);
        var sz = (float) Math.sin(z);
        m[0] = cz * cy;
        m[1] = cz * sy * sx - sz * cx;
        m[2] = cz * sy * cx + sz * sx;
        m[3] = sz * cy;
        m[4] = sz * sy * sx + cz * cx;
        m[5] = sz * sy * cx - cz * sx;
        m[6] = -sy;
        m[7] = cy * sx;
        m[8] = cy * cx;
    }
}
