package com.blib.internal.client.model;

import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import com.blib.api.client.model.v1.AzBone;
import com.blib.api.client.model.v1.AzRestPose;

/**
 * Baked skinned mesh, deformed each frame by {@link #joints()} with linear blend skinning (up to
 * {@link #MAX_INFLUENCES} weights per position). Renders as part of its owner {@link AzBone}.
 * <p>
 * Immutable and shared; use the indexed getters per frame. Inverse bind matrices come from the file's
 * {@link AzRestPose} via {@link #withBindPose}; an unbound mesh doesn't render.
 */
public final class GeoSkinnedMesh {

    public static final int MAX_INFLUENCES = 4;

    private final String name;

    private final String[] joints;

    private final MeshPolygons polygons;

    private final int[] influenceJoints;

    private final float[] influenceWeights;

    private final Matrix4fc @Nullable [] inverseBindMatrices;

    public GeoSkinnedMesh(
        String name,
        String[] joints,
        MeshPolygons polygons,
        int[] influenceJoints,
        float[] influenceWeights
    ) {
        this(name, joints, polygons, influenceJoints, influenceWeights, null);
    }

    private GeoSkinnedMesh(
        String name,
        String[] joints,
        MeshPolygons polygons,
        int[] influenceJoints,
        float[] influenceWeights,
        Matrix4fc @Nullable [] inverseBindMatrices
    ) {
        this.inverseBindMatrices = inverseBindMatrices;
        this.name = name;
        this.joints = joints.clone();
        this.polygons = polygons;
        this.influenceJoints = influenceJoints.clone();
        this.influenceWeights = influenceWeights.clone();
    }

    public String name() {
        return name;
    }

    public String[] joints() {
        return joints.clone();
    }

    public int jointCount() {
        return joints.length;
    }

    public String joint(int index) {
        return joints[index];
    }

    public MeshPolygons polygons() {
        return polygons;
    }

    public int positionCount() {
        return polygons.positionCount();
    }

    public int[] influenceJoints() {
        return influenceJoints.clone();
    }

    public float[] influenceWeights() {
        return influenceWeights.clone();
    }

    public int influenceJoint(int i) {
        return influenceJoints[i];
    }

    public float influenceWeight(int i) {
        return influenceWeights[i];
    }

    public boolean isBound() {
        return inverseBindMatrices != null;
    }

    public Matrix4fc @Nullable [] inverseBindMatrices() {
        return inverseBindMatrices != null ? inverseBindMatrices.clone() : null;
    }

    /**
     * Inverse rest transform of joint {@code index}. Read-only: the matrix is shared by every copy of the model.
     *
     * @throws IllegalStateException if the mesh is not bound
     */
    public Matrix4fc inverseBindMatrix(int index) {
        if (inverseBindMatrices == null) {
            throw new IllegalStateException("Skinned mesh '" + name + "' is not bound");
        }

        return inverseBindMatrices[index];
    }

    /**
     * Returns a bound copy of this mesh.
     *
     * @param restJointMatrices model-space rest transform of each joint, parallel to {@link #joints()}
     */
    public GeoSkinnedMesh withBindPose(Matrix4fc[] restJointMatrices) {
        if (restJointMatrices.length != joints.length) {
            throw new IllegalArgumentException(
                "Skinned mesh '" + name + "' has " + joints.length + " joints but " + restJointMatrices.length
                    + " rest matrices were given"
            );
        }

        Matrix4fc[] inverse = new Matrix4fc[restJointMatrices.length];

        for (int i = 0; i < restJointMatrices.length; i++) {
            inverse[i] = new Matrix4f(restJointMatrices[i]).invert();
        }

        return new GeoSkinnedMesh(name, joints, polygons, influenceJoints, influenceWeights, inverse);
    }

    public boolean isEmpty() {
        return polygons.quadCount() == 0;
    }
}
