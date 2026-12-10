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

        // The old body only goes once the new one is really in the world. A spawn refused (the new type's mod is not
        // loaded, an event cancelled it) used to discard the old one anyway and report success, deleting the mob.
        if (!level.addFreshEntity(newEntity)) {
            return EntityTransitionResult.EntityCreation.INSTANCE;
        }

        oldEntity.discard();

        return new EntityTransitionResult.Success<>(newEntity);
    }

    public static void migrateEntityData(Entity oldEntity, Entity newEntity) {
        migrateEntityData(oldEntity, newEntity, DEFAULT_NBT_KEY_BLACKLIST);
    }

    public static void migrateEntityData(Entity oldEntity, Entity newEntity, Set<String> blacklistedKeys) {
        var oldEntityData = new CompoundTag();
        // saveWithoutId, not save: save writes nothing at all for an entity riding something, so a mob that grew or
        // changed strain in a boat or on a seat lost its strain, hive, genes and name.
        oldEntity.saveWithoutId(oldEntityData);

        // Drop the keys that must not carry over. Passengers stay with their vehicle, not the new form's data.
        blacklistedKeys.forEach(oldEntityData::remove);
        oldEntityData.remove("Passengers");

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
