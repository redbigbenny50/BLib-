package com.blib.api.client.model.v1;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.util.Collections;
import java.util.Map;

import com.blib.internal.client.model.Bone;
import com.blib.internal.client.model.BoneStructure;
import com.blib.internal.client.model.GeometryTree;

/**
 * The model-space bind transform of every bone, built from raw geometry data so live {@link AzBone} state can't affect
 * it. Skinned meshes measure joint movement against it; matrices follow {@link AzSkinning#mulBoneLocal}.
 */
public final class AzRestPose {

    public static final AzRestPose EMPTY = new AzRestPose(Map.of());

    private final Map<String, Matrix4fc> modelMatrices;

    private AzRestPose(Map<String, Matrix4fc> modelMatrices) {
        this.modelMatrices = modelMatrices;
    }

    public static AzRestPose of(GeometryTree geometryTree) {
        Object2ObjectOpenHashMap<String, Matrix4fc> matrices = new Object2ObjectOpenHashMap<>();

        for (BoneStructure structure : geometryTree.topLevelBones().values()) {
            collect(structure, new Matrix4f(), matrices);
        }

        return new AzRestPose(Collections.unmodifiableMap(matrices));
    }

    private static void collect(BoneStructure structure, Matrix4fc parent, Map<String, Matrix4fc> out) {
        Bone bone = structure.self();
        Matrix4f matrix = mulRestLocal(new Matrix4f(parent), bone);

        if (bone.name() != null) {
            out.put(bone.name(), matrix);
        }

        for (BoneStructure child : structure.children().values()) {
            collect(child, matrix, out);
        }
    }

    public static Matrix4f mulRestLocal(Matrix4f matrix, Bone bone) {
        double[] pivot = bone.pivot();
        double[] rotation = bone.rotation();

        return AzSkinning.mulLocal(
            matrix,
            0f,
            0f,
            0f,
            (float) -component(pivot, 0),
            (float) component(pivot, 1),
            (float) component(pivot, 2),
            (float) Math.toRadians(-component(rotation, 0)),
            (float) Math.toRadians(-component(rotation, 1)),
            (float) Math.toRadians(component(rotation, 2)),
            1f,
            1f,
            1f
        );
    }

    private static double component(double @Nullable [] vector, int index) {
        return vector != null && vector.length > index ? vector[index] : 0d;
    }

    public @Nullable Matrix4fc modelMatrix(String boneName) {
        return modelMatrices.get(boneName);
    }

    public boolean contains(String boneName) {
        return modelMatrices.containsKey(boneName);
    }
}
