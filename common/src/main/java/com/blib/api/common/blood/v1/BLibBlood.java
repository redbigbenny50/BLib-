package com.blib.api.common.blood.v1;

import net.minecraft.world.level.Level;

import com.blib.mod.common.registry.init.BLibGameRules;

/**
 * Advanced blood, server side. The blood types themselves are data: see {@link BloodType}.
 */
public final class BLibBlood {

    private BLibBlood() {}

    /** Whether the advancedBlood game rule is on in this level's world. Server levels only; false on a client level. */
    public static boolean isEnabled(Level level) {
        return !level.isClientSide && level.getGameRules().getBoolean(BLibGameRules.ADVANCED_BLOOD);
    }

    /**
     * Runs a strike made with a hand vanilla would not assume (an off-hand weapon), so the blood from that hit goes on
     * the weapon in that hand. Server thread only; returns what the strike returned.
     */
    public static boolean strikeWith(
        net.minecraft.world.entity.LivingEntity striker,
        net.minecraft.world.InteractionHand hand,
        java.util.function.BooleanSupplier strike
    ) {
        return com.blib.mod.common.blood.BloodServer.strikeWith(striker, hand, strike);
    }

    /** The blood this entity bleeds, by the server's data packs. */
    public static BloodType typeOf(net.minecraft.world.entity.Entity entity) {
        return BloodTypeRegistry.SERVER.of(entity);
    }
}
