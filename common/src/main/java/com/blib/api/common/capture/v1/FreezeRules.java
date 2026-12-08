package com.blib.api.common.capture.v1;

import net.minecraft.world.entity.LivingEntity;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Shared freeze-solid rules, so the freezing mods and mobs with their own rules need no direct dependency:
 * {@link #isSolidImmune} (never frozen solid), {@link #healthFraction} (health share a hostile must be down to) and
 * {@link #isFrozen}.
 */
public final class FreezeRules {

    private static final List<Predicate<LivingEntity>> SOLID_IMMUNE = new CopyOnWriteArrayList<>();

    private static final List<Function<LivingEntity, Float>> HEALTH_FRACTIONS = new CopyOnWriteArrayList<>();

    private static final List<Predicate<LivingEntity>> FROZEN = new CopyOnWriteArrayList<>();

    private FreezeRules() {}

    public static void registerSolidImmunity(Predicate<LivingEntity> immune) {
        SOLID_IMMUNE.add(immune);
    }

    /** A rule giving a mob its own health share, or null to leave it to the next rule or the default. */
    public static void registerHealthFraction(Function<LivingEntity, Float> fraction) {
        HEALTH_FRACTIONS.add(fraction);
    }

    public static void registerFrozenCheck(Predicate<LivingEntity> frozen) {
        FROZEN.add(frozen);
    }

    public static boolean isSolidImmune(LivingEntity entity) {
        for (var immune : SOLID_IMMUNE) {
            if (immune.test(entity)) {
                return true;
            }
        }

        return false;
    }

    public static float healthFraction(LivingEntity entity, float fallback) {
        for (var rule : HEALTH_FRACTIONS) {
            var fraction = rule.apply(entity);

            if (fraction != null) {
                return fraction;
            }
        }

        return fallback;
    }

    /** Server side: status effects on mobs are not synced to clients. */
    public static boolean isFrozen(LivingEntity entity) {
        for (var frozen : FROZEN) {
            if (frozen.test(entity)) {
                return true;
            }
        }

        return false;
    }
}
