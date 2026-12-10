package com.blib.internal.common.goap;

import net.minecraft.world.entity.LivingEntity;

/**
 * Which entity classes run GOAP: those that override {@code blib$getGOAPGraphOrNull} (BLib adds it to every living
 * entity, returning null). Worked out once per class.
 */
public final class GoapUsers {

    private static final ClassValue<Boolean> USES_GOAP = new ClassValue<>() {

        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                return type.getMethod("blib$getGOAPGraphOrNull").getDeclaringClass() != LivingEntity.class;
            } catch (NoSuchMethodException | SecurityException e) {
                return false;
            }
        }
    };

    private GoapUsers() {}

    /** {@return whether this entity's class supplies a GOAP graph of its own} */
    public static boolean usesGoap(LivingEntity entity) {
        return USES_GOAP.get(entity.getClass());
    }
}
