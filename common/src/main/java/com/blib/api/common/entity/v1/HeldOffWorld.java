package com.blib.api.common.entity.v1;

import net.minecraft.world.entity.Entity;

import com.blib.internal.common.entityreference.BLibEntityReferenceManager;

/**
 * For a mod that takes an entity out of the world and keeps it elsewhere (saved data, a block entity) to bring it back
 * later with the same UUID. Removed with {@code UNLOADED_TO_CHUNK}, BLib takes it as unloaded in its chunk; when that
 * chunk loads without it, BLib decides it is gone and removes it from every faction and its reputation. Calling
 * {@link #held} right after the removal keeps those, and BLib tracks the entity again once it is added back.
 */
public final class HeldOffWorld {

    private HeldOffWorld() {}

    /** Server side, after {@code entity.remove(...)}; does nothing on the client. */
    public static void held(Entity entity) {
        if (entity.level().isClientSide) {
            return;
        }

        BLibEntityReferenceManager.INSTANCE.onEntityHeldOffWorld(entity.getUUID());
    }
}
