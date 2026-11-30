package com.blib.internal.client.model;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.util.ArrayDeque;
import java.util.List;

import com.blib.api.client.model.v1.AzBakedModel;
import com.blib.api.client.model.v1.AzBone;
import com.blib.api.client.model.v1.AzRestPose;
import com.blib.mod.BLib;

public abstract class AzBakedModelFactory {

    public abstract AzBakedModel constructGeoModel(GeometryTree geometryTree);

    public abstract AzBone constructBone(
        BoneStructure boneStructure,
        ModelProperties properties,
        @Nullable AzBone parent
    );

    public abstract GeoCube constructCube(Cube cube, ModelProperties properties, AzBone bone);

    /**
     * Construct a rigid {@link GeoMesh} from a bone's Bedrock {@code poly_mesh}. Positions are in the same absolute
     * bone space as cube origins.
     *
     * @return the mesh, or null if it has no drawable polygons
     */
    public @Nullable GeoMesh constructMesh(PolyMesh polyMesh, ModelProperties properties, AzBone bone) {
        MeshPolygons polygons = MeshPolygons.bake(
            polyMesh,
            (float) properties.textureWidth(),
            (float) properties.textureHeight()
        );
        GeoMesh mesh = GeoMesh.of(polygons);

        return mesh.isEmpty() ? null : mesh;
    }

    /**
     * Binds every skinned mesh in the bone tree to the geometry's rest pose, replacing each mesh with its bound copy.
     * Call this from {@link #constructGeoModel} once all bones are built; meshes left unbound don't render.
     * <p>
     * Joints the rest pose doesn't know (a name missing from the file) are bound to the owning bone's rest pose, which
     * is also what {@link AzBakedModel} falls back to when it resolves the joint, so those vertices stay rigid with the
     * owner.
     * </p>
     */
    public static void bindSkinnedMeshes(List<AzBone> topLevelBones, AzRestPose restPose) {
        ArrayDeque<AzBone> queue = new ArrayDeque<>(topLevelBones);

        while (!queue.isEmpty()) {
            AzBone bone = queue.poll();
            queue.addAll(bone.getChildBones());

            List<GeoSkinnedMesh> meshes = bone.getSkinnedMeshes();
            Matrix4fc ownerRest = restPose.modelMatrix(bone.getName());

            for (int m = 0; m < meshes.size(); m++) {
                GeoSkinnedMesh mesh = meshes.get(m);

                if (mesh.isBound()) {
                    continue;
                }

                Matrix4fc[] rest = new Matrix4fc[mesh.jointCount()];

                for (int i = 0; i < rest.length; i++) {
                    Matrix4fc jointRest = restPose.modelMatrix(mesh.joint(i));
                    rest[i] = jointRest != null ? jointRest : ownerRest != null ? ownerRest : IDENTITY;
                }

                if (ownerRest == null) {
                    BLib.LOGGER.warn(
                        "Skinned mesh '{}' is on bone '{}', which has no rest pose in its geometry",
                        mesh.name(),
                        bone.getName()
                    );
                }

                meshes.set(m, mesh.withBindPose(rest));
            }
        }
    }

    private static final Matrix4fc IDENTITY = new Matrix4f();

    /**
     * Construct a {@link GeoSkinnedMesh} from an {@code azurelib:skinned_meshes} entry. The mesh is unbound; it gets
     * its bind pose from {@link #bindSkinnedMeshes}. Influences are clamped to {@link GeoSkinnedMesh#MAX_INFLUENCES}
     * per position (strongest first) and renormalized; positions with no usable influence are bound to the first joint,
     * which the Blockbench plugin always writes as the armature itself.
     *
     * @return the mesh, or null if it has no drawable polygons or joints
     */
    public @Nullable GeoSkinnedMesh constructSkinnedMesh(
        SkinnedMesh skinnedMesh,
        ModelProperties properties,
        AzBone bone
    ) {
        String[] joints = skinnedMesh.joints();

        if (joints.length == 0) {
            return null;
        }

        MeshPolygons polygons = MeshPolygons.bake(
            skinnedMesh.mesh(),
            (float) properties.textureWidth(),
            (float) properties.textureHeight()
        );

        if (polygons.quadCount() == 0) {
            return null;
        }

        int max = GeoSkinnedMesh.MAX_INFLUENCES;
        int positionCount = polygons.positionCount();
        int[] influenceJoints = new int[positionCount * max];
        float[] influenceWeights = new float[positionCount * max];
        int[][] sourceJoints = skinnedMesh.influenceJoints();
        float[][] sourceWeights = skinnedMesh.influenceWeights();

        for (int p = 0; p < positionCount; p++) {
            int base = p * max;
            int count = 0;
            double total = 0d;

            if (p < sourceJoints.length) {
                int[] pj = sourceJoints[p];
                float[] pw = sourceWeights[p];

                for (int i = 0; i < pj.length; i++) {
                    int joint = pj[i];
                    float weight = pw[i];

                    if (joint < 0 || joint >= joints.length || !(weight > 0f)) {
                        continue;
                    }

                    if (count < max) {
                        influenceJoints[base + count] = joint;
                        influenceWeights[base + count] = weight;
                        count++;
                    } else {
                        int weakest = base;

                        for (int k = base + 1; k < base + max; k++) {
                            if (influenceWeights[k] < influenceWeights[weakest]) {
                                weakest = k;
                            }
                        }

                        if (weight > influenceWeights[weakest]) {
                            influenceJoints[weakest] = joint;
                            influenceWeights[weakest] = weight;
                        }
                    }
                }
            }

            for (int k = base; k < base + max; k++) {
                total += influenceWeights[k];
            }

            if (!(total > 0d)) {
                influenceJoints[base] = 0;
                influenceWeights[base] = 1f;
                continue;
            }

            for (int k = base; k < base + max; k++) {
                influenceWeights[k] = (float) (influenceWeights[k] / total);
            }
        }

        return new GeoSkinnedMesh(skinnedMesh.name(), joints, polygons, influenceJoints, influenceWeights);
    }

    public GeoQuad[] buildQuads(
        UVUnion uvUnion,
        VertexSet vertices,
        Cube cube,
        float textureWidth,
        float textureHeight,
        boolean mirror
    ) {
        return buildQuads(uvUnion, vertices, cube, textureWidth, textureHeight, mirror, false);
    }

    private static final Direction[] QUAD_DIRECTIONS = {
        Direction.WEST,
        Direction.EAST,
        Direction.NORTH,
        Direction.SOUTH,
        Direction.UP,
        Direction.DOWN };

    /** AzureLib 3.2.10: as above, and with {@code clipUvs} each face is trimmed to the texture (see GeoQuad). */
    public GeoQuad[] buildQuads(
        UVUnion uvUnion,
        VertexSet vertices,
        Cube cube,
        float textureWidth,
        float textureHeight,
        boolean mirror,
        boolean clipUvs
    ) {
        GeoQuad[] quads = new GeoQuad[6];

        for (int i = 0; i < QUAD_DIRECTIONS.length; i++) {
            GeoQuad quad = buildQuad(vertices, cube, uvUnion, textureWidth, textureHeight, mirror, QUAD_DIRECTIONS[i]);
            quads[i] = clipUvs ? GeoQuad.clipToTexture(quad) : quad;
        }

        return quads;
    }

    public GeoQuad buildQuad(
        VertexSet vertices,
        Cube cube,
        UVUnion uvUnion,
        float textureWidth,
        float textureHeight,
        boolean mirror,
        Direction direction
    ) {
        if (!uvUnion.isBoxUV()) {
            FaceUV faceUV = uvUnion.faceUV().fromDirection(direction);

            if (faceUV == null)
                return null;

            return GeoQuad.build(
                vertices.verticesForQuad(direction, false, mirror || cube.mirror() == Boolean.TRUE),
                faceUV.uv(),
                faceUV.uvSize(),
                faceUV.uvRotation(),
                textureWidth,
                textureHeight,
                mirror,
                direction
            );
        }

        double[] uv = cube.uv().boxUVCoords();
        double[] uvSize = cube.size();
        Vec3 uvSizeVec = new Vec3(Math.floor(uvSize[0]), Math.floor(uvSize[1]), Math.floor(uvSize[2]));
        double[][] uvData = switch (direction) {
            case WEST -> new double[][] {
                new double[] { uv[0] + uvSizeVec.z + uvSizeVec.x, uv[1] + uvSizeVec.z },
                new double[] { uvSizeVec.z, uvSizeVec.y }
            };
            case EAST -> new double[][] {
                new double[] { uv[0], uv[1] + uvSizeVec.z },
                new double[] { uvSizeVec.z, uvSizeVec.y }
            };
            case NORTH -> new double[][] {
                new double[] { uv[0] + uvSizeVec.z, uv[1] + uvSizeVec.z },
                new double[] { uvSizeVec.x, uvSizeVec.y }
            };
            case SOUTH -> new double[][] {
                new double[] { uv[0] + uvSizeVec.z + uvSizeVec.x + uvSizeVec.z, uv[1] + uvSizeVec.z },
                new double[] { uvSizeVec.x, uvSizeVec.y }
            };
            case UP -> new double[][] {
                new double[] { uv[0] + uvSizeVec.z, uv[1] },
                new double[] { uvSizeVec.x, uvSizeVec.z }
            };
            case DOWN -> new double[][] {
                new double[] { uv[0] + uvSizeVec.z + uvSizeVec.x, uv[1] + uvSizeVec.z },
                new double[] { uvSizeVec.x, -uvSizeVec.z }
            };
        };

        return GeoQuad.build(
            vertices.verticesForQuad(direction, true, mirror || cube.mirror() == Boolean.TRUE),
            uvData[0],
            uvData[1],
            FaceUV.Rotation.NONE,
            textureWidth,
            textureHeight,
            mirror,
            direction
        );
    }
}
