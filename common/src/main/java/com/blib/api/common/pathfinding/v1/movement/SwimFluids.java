package com.blib.api.common.pathfinding.v1.movement;

import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.material.FluidState;

/**
 * Nov 10 - "is it swimming?", for mobs that swim in lava as well as water (the nether strains: [stated] they "should
 * treat lava the same as water"). Every BLib check that used to ask only about water asks here, with the mob's own lava
 * flag.
 */
public final class SwimFluids {

    /**
     * {@return whether this fluid is one the mob swims in}
     *
     * @param fluid       the fluid
     * @param swimsInLava whether lava counts
     */
    public static boolean isSwimFluid(FluidState fluid, boolean swimsInLava) {
        return fluid.is(FluidTags.WATER) || (swimsInLava && fluid.is(FluidTags.LAVA));
    }

    /**
     * {@return whether the entity is in a fluid it swims in} Water as vanilla's isInWater; lava as isInLava.
     *
     * @param entity      the entity
     * @param swimsInLava whether lava counts
     */
    public static boolean isInSwimFluid(Entity entity, boolean swimsInLava) {
        return entity.isInWater() || (swimsInLava && entity.isInLava());
    }

    /**
     * {@return whether the entity's eyes are under a fluid it swims in}
     *
     * @param entity      the entity
     * @param swimsInLava whether lava counts
     */
    public static boolean isUnderSwimFluid(Entity entity, boolean swimsInLava) {
        return entity.isUnderWater() || (swimsInLava && entity.isEyeInFluid(FluidTags.LAVA));
    }

    private SwimFluids() {}
}
