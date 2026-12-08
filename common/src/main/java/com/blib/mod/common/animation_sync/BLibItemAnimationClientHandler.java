package com.blib.mod.common.animation_sync;

import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;

import com.blib.api.client.animation.v1.command.AzCommand;
import com.blib.api.client.animation.v1.command.AzTarget;
import com.blib.api.client.animation.v1.command.play_behavior.AzPlayBehaviorRegistry;
import com.blib.api.client.animation.v1.command.play_behavior.AzPlayBehaviors;

/**
 * Client side of the item animation sync.
 * <p>
 * The stack is resolved from the hand, not a slot or a copy: the animator is cached on the ItemStack object, so the
 * command must be dispatched against the very stack the renderer will use.
 */
public final class BLibItemAnimationClientHandler {

    /** {@code -Dblib.animsync.debug=true}: logs every synced clip and the track state it met. Off by default. */
    private static final boolean DEBUG = Boolean.getBoolean("blib.animsync.debug");

    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("blib/animsync");

    private record DedupeKey(
        int entityId,
        boolean offhand,
        String track,
        String animation
    ) {}

    private static final java.util.Map<DedupeKey, Long> RECENT = new java.util.HashMap<>();

    private BLibItemAnimationClientHandler() {
        throw new UnsupportedOperationException();
    }

    public static void handle(S2CItemAnimationPayload payload) {
        var level = Minecraft.getInstance().level;

        if (level == null) {
            return;
        }

        if (!(level.getEntity(payload.entityId()) instanceof LivingEntity holder)) {
            return;
        }

        var stack = holder.getItemInHand(payload.offhand() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND);

        if (stack.isEmpty()) {
            return;
        }

        // A loop yields to a one-shot that is still running. The idle loop is re-sent every tick and idempotent
        // dispatch only checks whether this sequence is already active, so it would play over the one-shot. The
        // check lives here, next to the track, because only the track knows it is mid one-shot.
        var behavior = AzPlayBehaviorRegistry.getOrNull(payload.behavior());

        if (behavior == null) {
            behavior = AzPlayBehaviors.PLAY_ONCE;
        }

        var loop = behavior == AzPlayBehaviors.LOOP;

        // Drop the second copy. BLibItemAnimationSync sends to the holder's trackers and to the holder; on NeoForge the
        // tracker send already includes self, so the holder gets every clip twice (on Fabric the explicit send is
        // needed). A duplicate one-shot would replay, so dedupe by stack + track + clip within one game tick.
        var key = new DedupeKey(payload.entityId(), payload.offhand(), payload.trackName(), payload.animationName());
        var now = level.getGameTime();
        var last = RECENT.put(key, now);

        if (last != null && last == now) {
            if (DEBUG) {
                LOGGER.info(
                    "[animsync] t={} dropped duplicate {} on {}",
                    now,
                    payload.animationName(),
                    payload.offhand() ? "offhand" : "mainhand"
                );
            }

            return;
        }

        if (RECENT.size() > 256) {
            RECENT.values().removeIf(tick -> now - tick > 20);
        }

        if (DEBUG) {
            var animator =
                com.blib.internal.client.animation.AzAnimatorAccessor.<java.util.UUID, net.minecraft.world.item.ItemStack>getOrNull(stack);
            var track = animator == null ? null : animator.getAnimationTrackContainer().getOrNull(payload.trackName());
            var current = track == null || track.currentAnimation() == null
                ? "none"
                : track.currentAnimation().animation().name() + "/" + track.currentAnimation().playBehavior().name();

            LOGGER.info(
                "[animsync] t={} recv {} {} on {} | track current={} state={} queue={}",
                level.getGameTime(),
                payload.animationName(),
                behavior.name(),
                payload.offhand() ? "offhand" : "mainhand",
                current,
                track == null
                    ? "no-track"
                    : (track.stateMachine().isStopped()
                        ? "STOP"
                        : track.stateMachine().isPlaying() ? "PLAY" : track.stateMachine().isTransitioning() ? "TRANSITION" : "PAUSE"),
                track == null ? -1 : track.animationQueue().size()
            );
        }

        if (loop && isOneShotRunning(stack, payload.trackName())) {
            // Queue the loop behind a play-once so the idle resumes the instant the one-shot ends, not a tick later
            // (the gap lets the bones drift toward rest). A held clip is left alone, and so is a queue that already
            // has something waiting, so the per-tick re-send cannot pile up copies.
            queueLoopBehindPlayOnce(holder, stack, payload, behavior);
            return;
        }

        // A loop is idempotent so a repeat send does not restart it and jitter the model; a one-shot replays,
        // because the same event happening twice must animate twice.
        var builder = loop
            ? AzCommand.<net.minecraft.world.item.ItemStack>idempotent()
            : AzCommand.<net.minecraft.world.item.ItemStack>replay();

        builder
            .play(
                AzTarget.track(payload.trackName()),
                payload.animationName(),
                behavior
            )
            .build()
            .dispatchForItem(holder, stack);
    }

    private static boolean isOneShotRunning(net.minecraft.world.item.ItemStack stack, String trackName) {
        var animator = com.blib.internal.client.animation.AzAnimatorAccessor.<java.util.UUID, net.minecraft.world.item.ItemStack>getOrNull(
            stack
        );

        if (animator == null) {
            return false;
        }

        var track = animator.getAnimationTrackContainer().getOrNull(trackName);

        if (track == null) {
            return false;
        }

        var current = track.currentAnimation();

        return current != null
            && current.playBehavior() != AzPlayBehaviors.LOOP
            && !track.stateMachine().isStopped();
    }

    private static void queueLoopBehindPlayOnce(
        LivingEntity holder,
        net.minecraft.world.item.ItemStack stack,
        S2CItemAnimationPayload payload,
        com.blib.api.client.animation.v1.command.play_behavior.AzPlayBehavior behavior
    ) {
        var animator = com.blib.internal.client.animation.AzAnimatorAccessor.<java.util.UUID, net.minecraft.world.item.ItemStack>getOrNull(
            stack
        );

        if (animator == null) {
            return;
        }

        var track = animator.getAnimationTrackContainer().getOrNull(payload.trackName());

        if (track == null || track.currentAnimation() == null) {
            return;
        }

        if (track.currentAnimation().playBehavior() != AzPlayBehaviors.PLAY_ONCE) {
            return;
        }

        // The running clip counts as a queue entry: the play state starts a clip with peek(), so a one-shot sits at
        // the head of the queue for its whole run. Count only what is queued beyond it.
        var queue = track.animationQueue();
        var pending = queue.size() - (queue.peek() == track.currentAnimation() ? 1 : 0);

        if (pending > 0) {
            return;
        }

        AzCommand.<net.minecraft.world.item.ItemStack>enqueueing()
            .play(AzTarget.track(payload.trackName()), payload.animationName(), behavior)
            .build()
            .dispatchForItem(holder, stack);
    }
}
