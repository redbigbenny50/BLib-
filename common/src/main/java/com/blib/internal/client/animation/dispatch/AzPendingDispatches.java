package com.blib.internal.client.animation.dispatch;

import net.minecraft.Util;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Consumer;

import com.blib.api.client.animation.v1.animator.AzAnimator;
import com.blib.mod.BLib;

/**
 * Animation commands sent before an animator exists, replayed when {@link com.blib.internal.client.render.AzProvider
 * AzProvider} creates one, so a new mob doesn't render a T-pose. Unlike AzureLib, capped at {@value #MAX_QUEUED} newest
 * per animatable and expiring after {@value #EXPIRY_MILLIS} ms, since off-screen mobs never get an animator but are
 * dispatched to every tick. Weak keys; client thread only.
 */
public final class AzPendingDispatches {

    /** The most commands held for one animatable; older ones are dropped first. */
    public static final int MAX_QUEUED = 32;

    /** How long a queued command lives. */
    public static final long EXPIRY_MILLIS = 10_000L;

    private static final Map<Object, Pending> PENDING = new WeakHashMap<>();

    private AzPendingDispatches() {
        throw new UnsupportedOperationException();
    }

    /** Queues {@code dispatch} to run on {@code animatable}'s animator once it exists. */
    public static synchronized void enqueue(Object animatable, Consumer<AzAnimator<?, ?>> dispatch) {
        PENDING.computeIfAbsent(animatable, $ -> new Pending()).add(Util.getMillis(), dispatch);
    }

    /** Replays and clears everything queued for {@code animatable} onto {@code animator}. */
    public static void flush(Object animatable, AzAnimator<?, ?> animator) {
        Pending pending;

        synchronized (AzPendingDispatches.class) {
            pending = PENDING.remove(animatable);
        }

        if (pending == null) {
            return;
        }

        var cutoff = Util.getMillis() - EXPIRY_MILLIS;
        var replayed = 0;

        // Outside the lock: a replayed command may dispatch again (a sequence advancing), which re-enters enqueue.
        for (var entry : pending.queued) {
            if (entry.queuedMillis() >= cutoff) {
                entry.dispatch().accept(animator);
                replayed++;
            }
        }

        BLib.LOGGER.debug("Replayed {} queued animation command(s) for {}", replayed, animatable);
    }

    /** How many animatables have commands waiting. Diagnostics only. */
    public static synchronized int size() {
        return PENDING.size();
    }

    private record Queued(
        long queuedMillis,
        Consumer<AzAnimator<?, ?>> dispatch
    ) {}

    private static final class Pending {

        private final ArrayDeque<Queued> queued = new ArrayDeque<>();

        private void add(long now, Consumer<AzAnimator<?, ?>> dispatch) {
            if (queued.size() >= MAX_QUEUED) {
                queued.pollFirst();
            }

            queued.addLast(new Queued(now, dispatch));
        }
    }
}
