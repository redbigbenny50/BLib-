package com.blib.api.client.render.v1.dismemberment;

import net.minecraft.world.entity.LivingEntity;

import com.blib.api.client.model.v1.AzBone;
import com.blib.api.client.render.v1.AzRendererConfig;
import com.blib.api.client.render.v1.BoneVisibilityFilter;
import com.blib.api.common.dismemberment.v1.Dismemberable;
import com.blib.api.common.dismemberment.v1.LimbVisualsRegistry;

/**
 * {@link BoneVisibilityFilter} that hides the root and companion bones of detached limbs (children are skipped with
 * them). {@code AzModelRenderer} already applies {@link #isDetachedBone(AzBone, Object)} on every render, so the
 * instance form is only for custom filter pipelines.
 */
public final class DismembermentBoneVisibilityFilter<T extends LivingEntity> implements BoneVisibilityFilter<T> {

    @Override
    public boolean shouldHideBone(AzBone bone, T animatable) {
        return isDetachedBone(bone, animatable);
    }

    /**
     * Always-on check used by {@code AzModelRenderer}; returns {@code false} for anything not {@link Dismemberable}. Bone
     * names are read live from {@link LimbVisualsRegistry} so resource reloads apply at once.
     */
    public static boolean isDetachedBone(AzBone bone, Object animatable) {
        if (!(animatable instanceof Dismemberable dismemberable) || !(animatable instanceof LivingEntity living)) {
            return false;
        }

        var manager = dismemberable.getDismembermentManager();

        // Runs for every bone of every Dismemberable entity each frame; the common case (nothing detached) must not
        // allocate or iterate.
        if (!manager.hasAnyDetached()) {
            return false;
        }

        var detached = manager.getDetachedLimbIds();

        var boneName = bone.getName();
        var sourceType = living.getType();

        for (var limbId : detached) {
            var visuals = LimbVisualsRegistry.get(sourceType, limbId);
            if (visuals == null) {
                continue;
            }
            if (visuals.rootBoneName().equals(boneName)) {
                return true;
            }
            for (var companion : visuals.companionBoneNames()) {
                if (companion.equals(boneName)) {
                    return true;
                }
            }
        }

        return false;
    }
}
