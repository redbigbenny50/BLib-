package com.blib.api.common.shield.v1;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * Opts any {@link Item} into BLib's shield blocking without extending vanilla's
 * {@link net.minecraft.world.item.ShieldItem}. While in use, hits within {@link BLibShieldConfig#blockAngleDegrees} go
 * to {@link #onBlocked}, which sets the {@link BlockResult#damageReduction()} and any disable cooldown. Vanilla's own
 * shield handling is skipped for these items.
 */
public interface BLibShieldItem {

    /**
     * Static configuration for this shield item. Should typically be a {@code static final} constant on the
     * implementing class — BLib calls this every time it needs use-duration, block-cone, or block-sound, so cheap to
     * return is worth more than per-stack flexibility.
     */
    BLibShieldConfig getShieldConfig();

    /**
     * Called when {@code user} is using this shield, the cone check has passed, and the hit is about to be applied.
     * Return a {@link BlockResult} describing how much damage to absorb and whether the shield should be disabled
     * afterward.
     *
     * @param user   The entity holding the shield. May be a player or any other living entity.
     * @param stack  The shield {@link ItemStack} being used. Mutate this if you want to apply durability damage.
     * @param source The damage source being blocked (attacker, projectile origin, magic, etc.).
     * @param damage The incoming damage amount before any reduction. The returned result's reduction is applied to this
     *               value.
     */
    BlockResult onBlocked(LivingEntity user, ItemStack stack, DamageSource source, float damage);
}
