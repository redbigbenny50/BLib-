package com.blib.mod.common.blood;

import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ShearsItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.TridentItem;

/**
 * Nov 26 - how a blow was dealt, which decides the shape of the spray. After Cruor's (raiiiden, used with permission):
 * fire, drowning, magic, starving, suffocating and the like draw no blood at all.
 */
public enum DamageCategory {

    SHARP,
    BLUNT,
    PIERCE,
    EXPLOSION,
    FALL,
    NONE;

    private static final DamageCategory[] VALUES = values();

    public static DamageCategory byId(int id) {
        return id >= 0 && id < VALUES.length ? VALUES[id] : NONE;
    }

    public static DamageCategory of(DamageSource source) {
        if (
            source.is(DamageTypeTags.IS_FIRE)
                || source.is(DamageTypeTags.IS_DROWNING)
                || source.is(DamageTypeTags.IS_FREEZING)
                || source.is(DamageTypeTags.IS_LIGHTNING)
                || source.is(DamageTypes.MAGIC)
                || source.is(DamageTypes.INDIRECT_MAGIC)
                || source.is(DamageTypes.WITHER)
                || source.is(DamageTypes.STARVE)
                || source.is(DamageTypes.IN_WALL)
                || source.is(DamageTypes.DRY_OUT)
                || source.is(DamageTypes.FELL_OUT_OF_WORLD)
                || source.is(DamageTypes.GENERIC_KILL)
                || source.is(DamageTypes.OUTSIDE_BORDER)
                || source.is(DamageTypes.DRAGON_BREATH)
        ) {
            return NONE;
        }

        if (source.is(DamageTypeTags.IS_EXPLOSION) || source.is(DamageTypes.SONIC_BOOM)) {
            return EXPLOSION;
        }

        if (source.is(DamageTypeTags.IS_FALL) || source.is(DamageTypes.FLY_INTO_WALL)) {
            return FALL;
        }

        if (
            source.is(DamageTypeTags.IS_PROJECTILE)
                || source.getDirectEntity() instanceof Projectile
                || source.is(DamageTypes.STING)
                || source.is(DamageTypes.CACTUS)
                || source.is(DamageTypes.SWEET_BERRY_BUSH)
                || source.is(DamageTypes.STALAGMITE)
                || source.is(DamageTypes.FALLING_STALACTITE)
                || source.is(DamageTypes.THORNS)
        ) {
            return PIERCE;
        }

        if (source.getEntity() instanceof LivingEntity attacker && source.getDirectEntity() == attacker) {
            return isSharp(attacker.getMainHandItem()) ? SHARP : BLUNT;
        }

        return BLUNT;
    }

    public static boolean isSharp(ItemStack stack) {
        return !stack.isEmpty()
            && (stack.getItem() instanceof SwordItem
                || stack.getItem() instanceof AxeItem
                || stack.getItem() instanceof TridentItem
                || stack.getItem() instanceof ShearsItem);
    }
}
