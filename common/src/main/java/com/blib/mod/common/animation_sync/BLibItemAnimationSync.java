package com.blib.mod.common.animation_sync;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;

import com.blib.api.client.animation.v1.command.play_behavior.AzPlayBehavior;
import com.blib.api.client.animation.v1.command.play_behavior.AzPlayBehaviors;
import com.blib.mod.BLib;

/**
 * Server-side entry point for playing an item animation on every client that can see the holder. {@code AzCommand} only
 * dispatches locally, and a locally dispatched loop is lost because the renderer gets a new stack each frame.
 */
public final class BLibItemAnimationSync {

    private BLibItemAnimationSync() {
        throw new UnsupportedOperationException();
    }

    /**
     * Plays an animation on the item in the given hand, on every client tracking the holder.
     * <p>
     * Sent to tracking players and the holder: tracking alone omits the holder, whose first-person view matters most
     * for a held item.
     */
    public static void play(
        Entity holder,
        InteractionHand hand,
        String trackName,
        String animationName,
        boolean loop
    ) {
        play(holder, hand, trackName, animationName, loop ? AzPlayBehaviors.LOOP : AzPlayBehaviors.PLAY_ONCE);
    }

    /**
     * Plays a clip with an explicit behaviour on every tracking client and the holder; the way to sync a held clip (a
     * wrist door that stays open until something closes it), which is neither a loop nor a one-shot. The behaviour
     * crosses the wire by registry name; one registered on only one side resolves to PLAY_ONCE on the other.
     */
    public static void play(
        Entity holder,
        InteractionHand hand,
        String trackName,
        String animationName,
        AzPlayBehavior behavior
    ) {
        if (holder.level().isClientSide) {
            return;
        }

        var payload = new S2CItemAnimationPayload(
            holder.getId(),
            hand == InteractionHand.OFF_HAND,
            trackName,
            animationName,
            behavior.name()
        );

        BLib.MOD.networking().sendToAllClientsTrackingEntity(holder, payload);

        if (holder instanceof ServerPlayer serverPlayer) {
            BLib.MOD.networking().sendToClient(serverPlayer, payload);
        }
    }
}
