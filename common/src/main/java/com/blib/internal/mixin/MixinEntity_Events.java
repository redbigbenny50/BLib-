package com.blib.internal.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityInLevelCallback;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.blib.internal.common.event.BLibGlobalEvents;

@Mixin(Entity.class)
public abstract class MixinEntity_Events {

    @Inject(at = @At("HEAD"), method = "setLevelCallback")
    private void blib$onLoad(EntityInLevelCallback levelCallback, CallbackInfo ci) {
        if (levelCallback == EntityInLevelCallback.NULL) {
            return;
        }

        var listeners = BLibGlobalEvents.ENTITY_LOAD.listeners();

        if (listeners.isEmpty()) {
            return;
        }

        var self = Entity.class.cast(this);

        for (var listener : listeners) {
            listener.invoke(self);
        }
    }

    @Inject(at = @At("HEAD"), method = "tick")
    private void blib$onTick(CallbackInfo ci) {
        var listeners = BLibGlobalEvents.ENTITY_TICK.listeners();

        if (listeners.isEmpty()) {
            return;
        }

        var self = Entity.class.cast(this);

        for (var listener : listeners) {
            listener.invoke(self);
        }
    }

    /**
     * The entity this thread is removing through {@code remove}, so the {@code setRemoved} hook does not fire twice.
     */
    @org.spongepowered.asm.mixin.Unique
    private static final ThreadLocal<Entity> BLIB$IN_REMOVE = new ThreadLocal<>();

    @Inject(at = @At("HEAD"), method = "remove")
    private void blib$onRemove(Entity.RemovalReason removalReason, CallbackInfo ci) {
        BLIB$IN_REMOVE.set(Entity.class.cast(this));
        var listeners = BLibGlobalEvents.ENTITY_REMOVE.listeners();

        if (listeners.isEmpty()) {
            return;
        }

        var self = Entity.class.cast(this);

        for (var listener : listeners) {
            listener.invoke(self, removalReason);
        }
    }

    @Inject(at = @At("RETURN"), method = "remove")
    private void blib$afterRemove(Entity.RemovalReason removalReason, CallbackInfo ci) {
        BLIB$IN_REMOVE.remove();
    }

    /**
     * Chunk unloads, a mob changing dimension and the mount a logging-out player rides (saved with the player) call
     * {@code setRemoved} directly, never {@code remove}, so without this the remove event never saw them: factions kept
     * counting unloaded members (queens, the empress) as loaded. Server side only, only the first removal, and not when
     * reached from {@code remove} (already fired above; the logging-out player itself goes through {@code remove}).
     */
    @Inject(at = @At("HEAD"), method = "setRemoved")
    private void blib$onSetRemoved(Entity.RemovalReason removalReason, CallbackInfo ci) {
        if (
            removalReason != Entity.RemovalReason.UNLOADED_TO_CHUNK
                && removalReason != Entity.RemovalReason.CHANGED_DIMENSION
                && removalReason != Entity.RemovalReason.UNLOADED_WITH_PLAYER
        ) {
            return;
        }

        var self = Entity.class.cast(this);

        if (self.getRemovalReason() != null || self.level().isClientSide() || BLIB$IN_REMOVE.get() == self) {
            return;
        }

        for (var listener : BLibGlobalEvents.ENTITY_REMOVE.listeners()) {
            listener.invoke(self, removalReason);
        }
    }
}
