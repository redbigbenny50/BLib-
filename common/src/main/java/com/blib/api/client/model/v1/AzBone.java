package com.blib.api.client.model.v1;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector4f;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.blib.internal.client.model.AzBoneMetadata;
import com.blib.internal.client.model.AzBoneSnapshot;
import com.blib.internal.client.model.GeoCube;
import com.blib.internal.client.model.GeoMesh;
import com.blib.internal.client.model.GeoSkinnedMesh;

public class AzBone {

    private final AzBoneMetadata metadata;

    private final List<AzBone> children = new ObjectArrayList<>();

    private final List<GeoCube> cubes = new ObjectArrayList<>();

    private final List<GeoMesh> meshes = new ObjectArrayList<>();

    private final List<GeoSkinnedMesh> skinnedMeshes = new ObjectArrayList<>();

    private AzSkinBinding[] skinBindings = new AzSkinBinding[0];

    private final Matrix4f modelSpaceMatrix = new Matrix4f();

    private final Matrix4f localSpaceMatrix = new Matrix4f();

    private final Matrix4f worldSpaceMatrix = new Matrix4f();

    private AzBoneSnapshot initialSnapshot;

    /** Matches {@code GeoHitboxProfile.HITBOX_GROUP_PREFIX}; repeated here so client code needs no common import. */
    private static final String HITBOX_GROUP_PREFIX = "hitbox_";

    private Boolean hitboxBone;

    private boolean hidden;

    private boolean lodHidden;

    private boolean childrenHidden = false;

    private final Vector3f pivot;

    private final Vector3f position;

    private final Vector3f rotation;

    private final Vector3f scale;

    private boolean positionChanged = false;

    private boolean rotationChanged = false;

    private boolean scaleChanged = false;

    private Matrix3f worldSpaceNormal = new Matrix3f();

    private boolean trackingMatrices;

    /** Blockbench locators baked onto this bone, by name. */
    private Map<String, AzBoneLocator> locators = Map.of();

    public AzBone(AzBoneMetadata metadata) {
        this.metadata = metadata;
        this.trackingMatrices = false;
        this.hidden = metadata.dontRender() == Boolean.TRUE;

        this.position = new Vector3f();
        this.pivot = new Vector3f();
        this.rotation = new Vector3f();
        this.scale = new Vector3f(1, 1, 1);

        this.worldSpaceNormal.identity();
        this.worldSpaceMatrix.identity();
        this.localSpaceMatrix.identity();
        this.modelSpaceMatrix.identity();
    }

    public String getName() {
        return metadata.name();
    }

    /**
     * The bone this one hangs from in the same model. A deep copy's bones point at their copied parents: the shared
     * metadata's parent is the template's bone, which nothing animates, so code reading a parent's live rotation or
     * matrix through a copy only ever saw the bind pose.
     */
    public AzBone getParent() {
        return copiedParent != null ? copiedParent : metadata.parent();
    }

    /** Set on deep copies (see {@link #getParent}); null on the baked template, which uses its metadata's parent. */
    private @org.jetbrains.annotations.Nullable AzBone copiedParent;

    public float getRotX() {
        return this.rotation.x;
    }

    public void setRotX(float value) {
        this.rotation.x = value;

        markRotationAsChanged();
    }

    public float getRotY() {
        return this.rotation.y;
    }

    public void setRotY(float value) {
        this.rotation.y = value;

        markRotationAsChanged();
    }

    public float getRotZ() {
        return this.rotation.z;
    }

    public void setRotZ(float value) {
        this.rotation.z = value;

        markRotationAsChanged();
    }

    public float getPosX() {
        return this.position.x;
    }

    public void setPosX(float value) {
        this.position.x = value;

        markPositionAsChanged();
    }

    public float getPosY() {
        return this.position.y;
    }

    public void setPosY(float value) {
        this.position.y = value;

        markPositionAsChanged();
    }

    public float getPosZ() {
        return this.position.z;
    }

    public void setPosZ(float value) {
        this.position.z = value;

        markPositionAsChanged();
    }

    public float getScaleX() {
        return this.scale.x;
    }

    public void setScaleX(float value) {
        this.scale.x = value;

        markScaleAsChanged();
    }

    public float getScaleY() {
        return this.scale.y;
    }

    public void setScaleY(float value) {
        this.scale.y = value;

        markScaleAsChanged();
    }

    public float getScaleZ() {
        return this.scale.z;
    }

    public void setScaleZ(float value) {
        this.scale.z = value;

        markScaleAsChanged();
    }

    public boolean isHidden() {
        return this.hidden;
    }

    /**
     * True for a Blockbench {@code hitbox_} group and everything inside it. These cubes only shape limb hitboxes on the
     * server; the renderer never draws them, whatever their hidden flag says. Worked out once and cached.
     */
    public boolean isHitboxBone() {
        var cached = this.hitboxBone;
        if (cached == null) {
            var parent = getParent();
            cached = getName().startsWith(HITBOX_GROUP_PREFIX) || (parent != null && parent.isHitboxBone());
            this.hitboxBone = cached;
        }
        return cached;
    }

    public void setHidden(boolean hidden) {
        this.hidden = hidden;

        setChildrenHidden(hidden);
    }

    public void setChildrenHidden(boolean hideChildren) {
        this.childrenHidden = hideChildren;
    }

    /** Whether this bone was hidden by the LOD system (not by the model or other code). */
    public boolean getLodHidden() {
        return lodHidden;
    }

    /** Marks whether this bone was hidden by the LOD system. */
    public void setLodHidden(boolean lodHidden) {
        this.lodHidden = lodHidden;
    }

    public float getPivotX() {
        return this.pivot.x;
    }

    public void setPivotX(float value) {
        this.pivot.x = value;
    }

    public float getPivotY() {
        return this.pivot.y;
    }

    public void setPivotY(float value) {
        this.pivot.y = value;
    }

    public float getPivotZ() {
        return this.pivot.z;
    }

    public void setPivotZ(float value) {
        this.pivot.z = value;
    }

    public boolean isHidingChildren() {
        return this.childrenHidden;
    }

    public void markScaleAsChanged() {
        this.scaleChanged = true;
    }

    public void markRotationAsChanged() {
        this.rotationChanged = true;
    }

    public void markPositionAsChanged() {
        this.positionChanged = true;
    }

    public boolean hasScaleChanged() {
        return this.scaleChanged;
    }

    public boolean hasRotationChanged() {
        return this.rotationChanged;
    }

    public boolean hasPositionChanged() {
        return this.positionChanged;
    }

    public void resetStateChanges() {
        this.scaleChanged = false;
        this.rotationChanged = false;
        this.positionChanged = false;
    }

    public AzBoneSnapshot getInitialAzSnapshot() {
        return this.initialSnapshot;
    }

    public List<AzBone> getChildBones() {
        return this.children;
    }

    public void saveInitialSnapshot() {
        if (this.initialSnapshot == null) {
            this.initialSnapshot = new AzBoneSnapshot(this);
        }
    }

    public Boolean getMirror() {
        return metadata.mirror();
    }

    public Double getInflate() {
        return metadata.inflate();
    }

    public Boolean shouldNeverRender() {
        return metadata.dontRender();
    }

    public Boolean getReset() {
        return metadata.reset();
    }

    public List<GeoCube> getCubes() {
        return this.cubes;
    }

    /** Each Blockbench locator's offset from this bone's pivot, and its rotation. */
    public Map<String, AzBoneLocator> getLocators() {
        return this.locators;
    }

    public void setLocators(Map<String, AzBoneLocator> locators) {
        this.locators = locators == null ? Map.of() : Map.copyOf(locators);
    }

    public List<GeoMesh> getMeshes() {
        return meshes;
    }

    public List<GeoSkinnedMesh> getSkinnedMeshes() {
        return skinnedMeshes;
    }

    public AzSkinBinding[] getSkinBindings() {
        return skinBindings;
    }

    public void setSkinBindings(AzSkinBinding[] skinBindings) {
        this.skinBindings = skinBindings != null ? skinBindings : new AzSkinBinding[0];
    }

    public boolean hasGeometry() {
        return !cubes.isEmpty() || !meshes.isEmpty() || !skinnedMeshes.isEmpty();
    }

    public boolean isTrackingMatrices() {
        return trackingMatrices;
    }

    public void setTrackingMatrices(boolean trackingMatrices) {
        this.trackingMatrices = trackingMatrices;
    }

    public Matrix4f getModelSpaceMatrix() {
        setTrackingMatrices(true);

        return this.modelSpaceMatrix;
    }

    public void setModelSpaceMatrix(Matrix4f matrix) {
        this.modelSpaceMatrix.set(matrix);
    }

    public Matrix4f getLocalSpaceMatrix() {
        setTrackingMatrices(true);

        return this.localSpaceMatrix;
    }

    public void setLocalSpaceMatrix(Matrix4f matrix) {
        this.localSpaceMatrix.set(matrix);
    }

    public Matrix4f getWorldSpaceMatrix() {
        setTrackingMatrices(true);

        return this.worldSpaceMatrix;
    }

    public void setWorldSpaceMatrix(Matrix4f matrix) {
        this.worldSpaceMatrix.set(matrix);
    }

    public Matrix3f getWorldSpaceNormal() {
        return worldSpaceNormal;
    }

    public void setWorldSpaceNormal(Matrix3f matrix) {
        this.worldSpaceNormal = matrix;
    }

    public Vector3d getLocalPosition() {
        Vector4f vec = getLocalSpaceMatrix().transform(new Vector4f(0, 0, 0, 1));

        return new Vector3d(vec.x(), vec.y(), vec.z());
    }

    public Vector3d getModelPosition() {
        Vector4f vec = getModelSpaceMatrix().transform(new Vector4f(0, 0, 0, 1));

        return new Vector3d(-vec.x() * 16f, vec.y() * 16f, vec.z() * 16f);
    }

    public void setModelPosition(Vector3d pos) {
        // Doesn't work on bones with parent transforms
        AzBone parent = getParent();
        Matrix4f matrix = (parent == null ? new Matrix4f().identity() : new Matrix4f(parent.getModelSpaceMatrix()))
            .invert();
        Vector4f vec = matrix.transform(
            new Vector4f(-(float) pos.x / 16f, (float) pos.y / 16f, (float) pos.z / 16f, 1)
        );

        updatePosition(-vec.x() * 16f, vec.y() * 16f, vec.z() * 16f);
    }

    public Vector3d getWorldPosition() {
        Vector4f vec = getWorldSpaceMatrix().transform(new Vector4f(0, 0, 0, 1));

        return new Vector3d(vec.x(), vec.y(), vec.z());
    }

    public Matrix4f getModelRotationMatrix() {
        Matrix4f matrix = new Matrix4f(getModelSpaceMatrix());
        matrix.m03(0);
        matrix.m13(0);
        matrix.m23(0);

        return matrix;
    }

    public Vector3d getPositionVector() {
        return new Vector3d(getPosX(), getPosY(), getPosZ());
    }

    public Vector3d getRotationVector() {
        return new Vector3d(getRotX(), getRotY(), getRotZ());
    }

    public Vector3d getScaleVector() {
        return new Vector3d(getScaleX(), getScaleY(), getScaleZ());
    }

    public void addRotationOffsetFromBone(AzBone source) {
        setRotX(getRotX() + source.getRotX() - source.getInitialAzSnapshot().getRotX());
        setRotY(getRotY() + source.getRotY() - source.getInitialAzSnapshot().getRotY());
        setRotZ(getRotZ() + source.getRotZ() - source.getInitialAzSnapshot().getRotZ());
    }

    public void updateRotation(float xRot, float yRot, float zRot) {
        setRotX(xRot);
        setRotY(yRot);
        setRotZ(zRot);
    }

    public void updatePosition(float posX, float posY, float posZ) {
        setPosX(posX);
        setPosY(posY);
        setPosZ(posZ);
    }

    public void updateScale(float scaleX, float scaleY, float scaleZ) {
        setScaleX(scaleX);
        setScaleY(scaleY);
        setScaleZ(scaleZ);
    }

    public void updatePivot(float pivotX, float pivotY, float pivotZ) {
        setPivotX(pivotX);
        setPivotY(pivotY);
        setPivotZ(pivotZ);
    }

    /**
     * Sets the transform without marking any channel as changed. Pose modifiers use it to undo their own writes, so the
     * next frame's controllers see the bone exactly as they left it.
     */
    public void setTransformUnmarked(Vector3fc position, Vector3fc rotation, Vector3fc scale) {
        this.position.set(position);
        this.rotation.set(rotation);
        this.scale.set(scale);
    }

    public AzBone deepCopy() {
        AzBone copy = new AzBone(this.metadata);

        copy.hidden = this.hidden;
        copy.lodHidden = this.lodHidden;
        copy.childrenHidden = this.childrenHidden;

        // Keep matrix tracking requested by hitboxes and bone attachments when the model is re-copied
        // (model swaps), and the baked locators.
        copy.trackingMatrices = this.trackingMatrices;
        copy.locators = this.locators;

        copy.pivot.set(this.pivot);
        copy.position.set(this.position);
        copy.rotation.set(this.rotation);
        copy.scale.set(this.scale);

        copy.modelSpaceMatrix.set(this.modelSpaceMatrix);
        copy.localSpaceMatrix.set(this.localSpaceMatrix);
        copy.worldSpaceMatrix.set(this.worldSpaceMatrix);

        copy.cubes.addAll(this.cubes); // shared: cubes are immutable
        copy.meshes.addAll(this.meshes);
        copy.skinnedMeshes.addAll(this.skinnedMeshes); // bindings are rebuilt by the copied AzBakedModel

        for (AzBone child : this.children) {
            var childCopy = child.deepCopy();
            childCopy.copiedParent = copy;
            copy.children.add(childCopy);
        }

        copy.saveInitialSnapshot();

        return copy;
    }

    public boolean equals(Object obj) {
        if (this == obj)
            return true;

        if (obj == null || getClass() != obj.getClass())
            return false;

        return hashCode() == obj.hashCode();
    }

    public int hashCode() {
        // Hand-rolled to avoid the varargs array Objects.hash allocates on every call.
        var result = 31 + Objects.hashCode(getName());
        result = 31 * result + (getParent() != null ? Objects.hashCode(getParent().getName()) : 0);
        result = 31 * result + getCubes().size();
        result = 31 * result + getMeshes().size() + getSkinnedMeshes().size();
        result = 31 * result + getChildBones().size();
        return result;
    }
}
