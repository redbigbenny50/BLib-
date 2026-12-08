package com.blib.api.common.entity.v1;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;

import java.util.Set;

public class EntityTransitionUtil {

    public static final Set<String> DEFAULT_NBT_KEY_BLACKLIST = Set.of("id", "UUID", "Pos", "Motion", "Rotation", "Health", "attributes");

    public static <T extends Entity> EntityTransitionResult transitionInto(Entity oldEntity, EntityType<T> newEntityType) {
        return transitionInto(oldEntity, newEntityType, DEFAULT_NBT_KEY_BLACKLIST);
    }

    /**
     * Transitions an entity into another type. When forced, obstruction and liquid checks are skipped.
     */
    public static <T extends Entity> EntityTransitionResult transitionInto(
        Entity oldEntity,
        EntityType<T> newEntityType,
        boolean force
    ) {
        return transitionInto(oldEntity, newEntityType, DEFAULT_NBT_KEY_BLACKLIST, force);
    }

    public static <T extends Entity> EntityTransitionResult transitionInto(
        Entity oldEntity,
        EntityType<T> newEntityType,
        Set<String> blacklistedKeys
    ) {
        return transitionInto(oldEntity, newEntityType, blacklistedKeys, false);
    }

    /**
     * Transitions an entity into another type while controlling which NBT keys are copied. When forced, obstruction and
     * liquid checks are skipped.
     */
    public static <T extends Entity> EntityTransitionResult transitionInto(
        Entity oldEntity,
        EntityType<T> newEntityType,
        Set<String> blacklistedKeys,
        boolean force
    ) {
        var level = oldEntity.level();

        if (level.isClientSide) {
            return EntityTransitionResult.ClientSide.INSTANCE;
        }

        var newEntity = newEntityType.create(level);

        if (newEntity == null) {
            return EntityTransitionResult.EntityCreation.INSTANCE;
        }

        // Position first: the obstruction and liquid checks below use the new entity's bounding box.
        newEntity.setPos(oldEntity.position());

        if (!force) {
            // Transitioned entity must not be colliding with blocks or spawn in liquid.
            var canFitAtPosition = level.noBlockCollision(newEntity, newEntity.getBoundingBox())
                && !level.containsAnyLiquid(newEntity.getBoundingBox());

            if (!canFitAtPosition) {
                // The new entity exists in a place where it can't be transitioned to.
                return EntityTransitionResult.Obstructed.INSTANCE;
            }
        }

        migrateEntityData(oldEntity, newEntity, blacklistedKeys);
        level.addFreshEntity(newEntity);
        oldEntity.discard();

        return new EntityTransitionResult.Success<>(newEntity);
    }

    public static void migrateEntityData(Entity oldEntity, Entity newEntity) {
        migrateEntityData(oldEntity, newEntity, DEFAULT_NBT_KEY_BLACKLIST);
    }

    public static void migrateEntityData(Entity oldEntity, Entity newEntity, Set<String> blacklistedKeys) {
        var oldEntityData = new CompoundTag();
        oldEntity.save(oldEntityData);

        // Drop the keys that must not carry over.
        blacklistedKeys.forEach(oldEntityData::remove);

        newEntity.load(oldEntityData);

        newEntity.moveTo(oldEntity.position(), oldEntity.getYRot(), oldEntity.getXRot());

        newEntity.setYRot(oldEntity.getYRot());
        newEntity.setXRot(oldEntity.getXRot());

        newEntity.setDeltaMovement(oldEntity.getDeltaMovement());

        // Synchronize the visual body rotation (if applicable for living entities).
        if (
            oldEntity instanceof LivingEntity oldLivingEntity
                && newEntity instanceof LivingEntity newLivingEntity
        ) {
            newLivingEntity.yBodyRot = oldLivingEntity.yBodyRot;
            newLivingEntity.yHeadRot = oldLivingEntity.yHeadRot;

            for (var effect : oldLivingEntity.getActiveEffects()) {
                newLivingEntity.addEffect(new MobEffectInstance(effect));
            }
        }

        // Synchronize persistence (if applicable for mobs).
        if (
            oldEntity instanceof Mob oldMobEntity
                && newEntity instanceof Mob newMobEntity
                && oldMobEntity.isPersistenceRequired()
        ) {
            newMobEntity.setPersistenceRequired();
        }
    }

    public sealed interface EntityTransitionResult {

        enum ClientSide implements EntityTransitionResult {
            INSTANCE
        }

        enum EntityCreation implements EntityTransitionResult {
            INSTANCE
        }

        enum Obstructed implements EntityTransitionResult {
            INSTANCE
        }

        record Success<T extends Entity>(T newEntity) implements EntityTransitionResult {}
    }
}
