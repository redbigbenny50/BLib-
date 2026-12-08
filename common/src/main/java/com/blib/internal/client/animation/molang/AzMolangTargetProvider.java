package com.blib.internal.client.animation.molang;

import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;

/**
 * Supplies the target for {@code query.has_target} and the {@code query.target_*_rotation} queries.
 * <p>
 * Vanilla never syncs {@link net.minecraft.world.entity.Mob#getTarget()} to the client, so implement this and return a
 * target you sync yourself (e.g. an entity id in {@link net.minecraft.network.syncher.SynchedEntityData}). Entities
 * without it fall back to {@code Mob#getTarget()}.
 */
public interface AzMolangTargetProvider {

    /**
     * @return the entity this one is attacking, or {@code null} if it has none
     */
    @Nullable
    Entity getMolangTarget();
}
