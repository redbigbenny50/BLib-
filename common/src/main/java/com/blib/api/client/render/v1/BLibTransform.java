package com.blib.api.client.render.v1;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.joml.Vector3f;

import java.util.List;

import com.blib.api.client.render.v1.item.BLibGeoBoneItemRenderer;
import com.blib.api.client.render.v1.item.BLibItemTransforms;

/**
 * A translation, rotation and scale for a {@link PoseStack}, with an optional pivot. Used by {@link BLibItemTransforms}
 * to place a {@link BLibGeoBoneItemRenderer}'s bone per {@link net.minecraft.world.item.ItemDisplayContext}. Applied
 * as translate, translate(pivot), rotate (Z-Y-X, matching the modeler), scale, translate(-pivot).
 *
 * @param translation Translation in blocks (1.0 = 16 pixels).
 * @param rotation    Rotation in degrees, composed Z-Y-X like the modeler's bone math.
 * @param scale       Per-axis scale.
 * @param pivot       Offset from {@code translation} that rotation and scale are applied around.
 */
public record BLibTransform(
    Vector3f translation,
    Vector3f rotation,
    Vector3f scale,
    Vector3f pivot
) {

    public static final BLibTransform IDENTITY = new BLibTransform(
        new Vector3f(0, 0, 0),
        new Vector3f(0, 0, 0),
        new Vector3f(1, 1, 1),
        new Vector3f(0, 0, 0)
    );

    /** Codec for a JOML {@link Vector3f}, serialized as a 3-element float array. Used by {@link #CODEC}. */
    public static final Codec<Vector3f> VEC3F_CODEC = Codec.FLOAT.listOf()
        .comapFlatMap(
            list -> list.size() == 3
                ? DataResult.success(new Vector3f(list.get(0), list.get(1), list.get(2)))
                : DataResult.error(() -> "Expected 3 floats for Vector3f, got " + list.size()),
            v -> List.of(v.x, v.y, v.z)
        );

    /**
     * JSON shape matches the vanilla item-model {@code display} entry (so Blockbench exports drop in), with
     * {@code pivot} added as a BLib extension. All four sub-fields are optional and default to the components of
     * {@link #IDENTITY}.
     */
    public static final Codec<BLibTransform> CODEC = RecordCodecBuilder.create(
        instance -> instance.group(
            VEC3F_CODEC.optionalFieldOf("translation", new Vector3f(0, 0, 0)).forGetter(BLibTransform::translation),
            VEC3F_CODEC.optionalFieldOf("rotation", new Vector3f(0, 0, 0)).forGetter(BLibTransform::rotation),
            VEC3F_CODEC.optionalFieldOf("scale", new Vector3f(1, 1, 1)).forGetter(BLibTransform::scale),
            VEC3F_CODEC.optionalFieldOf("pivot", new Vector3f(0, 0, 0)).forGetter(BLibTransform::pivot)
        ).apply(instance, BLibTransform::new)
    );

    public static BLibTransform of(float tx, float ty, float tz, float rx, float ry, float rz, float scale) {
        return new BLibTransform(
            new Vector3f(tx, ty, tz),
            new Vector3f(rx, ry, rz),
            new Vector3f(scale, scale, scale),
            new Vector3f(0, 0, 0)
        );
    }

    public static BLibTransform of(
        float tx,
        float ty,
        float tz,
        float rx,
        float ry,
        float rz,
        float scale,
        float px,
        float py,
        float pz
    ) {
        return new BLibTransform(
            new Vector3f(tx, ty, tz),
            new Vector3f(rx, ry, rz),
            new Vector3f(scale, scale, scale),
            new Vector3f(px, py, pz)
        );
    }

    public static BLibTransform of(Vector3f translation, Vector3f rotation, float scale) {
        return new BLibTransform(translation, rotation, new Vector3f(scale, scale, scale), new Vector3f(0, 0, 0));
    }

    public void apply(PoseStack poseStack) {
        poseStack.translate(translation.x, translation.y, translation.z);

        boolean hasPivot = pivot.x != 0 || pivot.y != 0 || pivot.z != 0;

        if (hasPivot) {
            poseStack.translate(pivot.x, pivot.y, pivot.z);
        }

        // Z-Y-X intrinsic — matches ModelerTransforms.applyBone exactly so the modeler gizmos (which build their
        // drag-math rotation matrices as Rz·Ry·Rx) compose identically with what's rendered. One convention across
        // entity-model editing and item-config editing, no per-frame conversion.
        if (rotation.z != 0) {
            poseStack.mulPose(Axis.ZP.rotationDegrees(rotation.z));
        }

        if (rotation.y != 0) {
            poseStack.mulPose(Axis.YP.rotationDegrees(rotation.y));
        }

        if (rotation.x != 0) {
            poseStack.mulPose(Axis.XP.rotationDegrees(rotation.x));
        }

        poseStack.scale(scale.x, scale.y, scale.z);

        if (hasPivot) {
            poseStack.translate(-pivot.x, -pivot.y, -pivot.z);
        }
    }
}
