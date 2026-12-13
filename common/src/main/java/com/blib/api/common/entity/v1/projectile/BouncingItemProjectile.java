package com.blib.api.common.entity.v1.projectile;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ThrowableItemProjectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;

import com.blib.internal.mixin.BlockBehaviourInvoker;

/**
 * Modified version of MrCrayfish's <a href=
 * "https://github.com/MrCrayfish/MrCrayfishGunMod/blob/1.19.X/src/main/java/com/mrcrayfish/guns/entity/ThrowableGrenadeEntity.java">ThrowableGrenadeEntity</a>.
 * Please go support MrCrayfish, he makes some awesome mods! :)
 */
public abstract class BouncingItemProjectile extends ThrowableItemProjectile {

    private static final double PERCENT_MOVEMENT_LOSS_ON_DIRECT_BOUNCE = -0.15;

    private static final double PERCENT_MOVEMENT_LOSS_ON_INDIRECT_BOUNCE = 0.5;

    protected boolean shouldBounce;

    protected int maxLife;

    protected BouncingItemProjectile(EntityType<? extends ThrowableItemProjectile> entityType, Level level) {
        super(entityType, level);
    }

    protected BouncingItemProjectile(EntityType<? extends ThrowableItemProjectile> entityType, double x, double y, double z, Level level) {
        super(entityType, x, y, z, level);
    }

    protected BouncingItemProjectile(EntityType<? extends ThrowableItemProjectile> entityType, LivingEntity livingEntity, Level level) {
        super(entityType, livingEntity, level);
    }

    protected void onDeath() {}

    @Override
    public void tick() {
        super.tick();

        if (this.shouldBounce && this.tickCount >= this.maxLife) {
            remove(RemovalReason.KILLED);
            onDeath();
        }
    }

    @Override
    protected void onHit(HitResult result) {
        HitResult.Type type = result.getType();
        if (type == HitResult.Type.BLOCK) {
            handleBlockHit(result);
        } else if (type == HitResult.Type.ENTITY) {
            handleEntityHit((EntityHitResult) result);
        }
    }

    /**
     * Handles the behavior when the projectile hits an entity. If the projectile is set to bounce, it will inflict
     * damage to the entity and bounce off in the opposite direction. If not, the projectile will be removed and trigger
     * the death behavior.
     *
     * @param result The result of the entity hit, providing details about the entity hit.
     */
    private void handleEntityHit(EntityHitResult result) {
        var entity = result.getEntity();

        if (this.shouldBounce) {
            double speed = this.getDeltaMovement().length();
            if (speed > 0.1) {
                entity.hurt(entity.damageSources().thrown(this, this.getOwner()), 1.0F);
            }
            this.bounce(
                Direction.getNearest(this.getDeltaMovement().x(), this.getDeltaMovement().y(), this.getDeltaMovement().z()).getOpposite()
            );
            this.setDeltaMovement(this.getDeltaMovement().multiply(0.25, 0.25, 0.25));
        } else {
            // The hit runs before vanilla moves the projectile, so it ends where its flight met the mob (an entity
            // hit's location is only the mob's feet), not where this tick began.
            var from = position();
            setPos(
                entity.getBoundingBox().inflate(0.3D).clip(from, from.add(getDeltaMovement())).orElse(entity.getBoundingBox().getCenter())
            );
            this.remove(RemovalReason.KILLED);
            onDeath();
        }
    }

    private void handleBlockHit(HitResult result) {
        BlockHitResult blockResult = (BlockHitResult) result;

        if (!this.shouldBounce) {
            // Ends on the face it struck, not where this tick's flight began (the hit runs before the move).
            var face = blockResult.getDirection();
            setPos(result.getLocation().add(face.getStepX() * 0.05D, face.getStepY() * 0.05D, face.getStepZ() * 0.05D));
            this.remove(RemovalReason.KILLED);
            onDeath();
            return;
        }

        double speed = getDeltaMovement().length();

        if (speed > 0.1) {
            var level = level();
            BlockPos resultPos = blockResult.getBlockPos();
            BlockState state = level.getBlockState(resultPos);
            SoundEvent event = ((BlockBehaviourInvoker) state.getBlock()).invokeGetSoundType(state).getStepSound();
            level.playSound(
                null,
                result.getLocation().x,
                result.getLocation().y,
                result.getLocation().z,
                event,
                SoundSource.AMBIENT,
                1.0F,
                1.0F
            );
        }

        // Bounces off the face it struck: without this it turned round where this tick's flight began, short of the
        // wall or floor (the hit runs before vanilla's move).
        var bounceFace = blockResult.getDirection();
        setPos(result.getLocation().add(bounceFace.getStepX() * 0.05D, bounceFace.getStepY() * 0.05D, bounceFace.getStepZ() * 0.05D));
        this.bounce(blockResult.getDirection());
    }

    /**
     * Alters the direction and magnitude of the projectile's movement based on the specified direction of impact.
     *
     * @param direction The direction in which the projectile should bounce, influencing how its movement vector will be
     *                  modified.
     */
    private void bounce(Direction direction) {
        switch (direction.getAxis()) {
            case X -> setDeltaMovement(
                getDeltaMovement().multiply(
                    PERCENT_MOVEMENT_LOSS_ON_DIRECT_BOUNCE,
                    PERCENT_MOVEMENT_LOSS_ON_INDIRECT_BOUNCE,
                    PERCENT_MOVEMENT_LOSS_ON_INDIRECT_BOUNCE
                )
            );
            case Y -> {
                setDeltaMovement(
                    getDeltaMovement().multiply(
                        PERCENT_MOVEMENT_LOSS_ON_INDIRECT_BOUNCE,
                        PERCENT_MOVEMENT_LOSS_ON_DIRECT_BOUNCE,
                        PERCENT_MOVEMENT_LOSS_ON_INDIRECT_BOUNCE
                    )
                );

                if (getDeltaMovement().y() < getGravity()) {
                    setDeltaMovement(getDeltaMovement().multiply(1, 0, 1));
                }
            }
            case Z -> setDeltaMovement(
                getDeltaMovement().multiply(
                    PERCENT_MOVEMENT_LOSS_ON_INDIRECT_BOUNCE,
                    PERCENT_MOVEMENT_LOSS_ON_INDIRECT_BOUNCE,
                    PERCENT_MOVEMENT_LOSS_ON_DIRECT_BOUNCE
                )
            );
        }
    }

    @Override
    public boolean isNoGravity() {
        return false;
    }
}
