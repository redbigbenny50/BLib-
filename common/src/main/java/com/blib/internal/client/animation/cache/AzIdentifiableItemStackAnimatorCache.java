package com.blib.internal.client.animation.cache;

import net.minecraft.Util;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.blib.api.client.animation.v1.animator.AzItemAnimator;
import com.blib.api.client.animation.v1.animator.AzItemAnimatorView;
import com.blib.internal.client.animation.dispatch.AzPendingDispatches;
import com.blib.internal.client.model.AzBakedModelCache;
import com.blib.internal.common.diagnostics.BLibDiagnosticSwitches;
import com.blib.mod.common.registry.init.BLibDataComponents;

/**
 * Client-side animators for identity items, keyed by the stack's {@code AZ_ID}. Not a {@code WeakHashMap}, since the
 * animator references its own key; entries unused for {@link BLibDiagnosticSwitches#ITEM_ANIMATOR_EXPIRY_MILLIS} are
 * swept instead. Commands for a view without an animator yet are queued ({@link #dispatchOrQueue}) with the limits in
 * {@link AzPendingDispatches}. {@code -Dblib.itemAnimatorExpiry=false} keeps entries forever.
 */
public class AzIdentifiableItemStackAnimatorCache {

    private static final long SWEEP_INTERVAL_MILLIS = 5_000L;

    private static final AzIdentifiableItemStackAnimatorCache INSTANCE = new AzIdentifiableItemStackAnimatorCache();

    /**
     * One map per {@link AzItemAnimatorView}, so a stack can have a first-person animator alongside its default one.
     */
    private final Map<AzItemAnimatorView, Map<UUID, Entry>> animatorsByView = new java.util.EnumMap<>(AzItemAnimatorView.class);

    {
        for (var view : AzItemAnimatorView.values()) {
            animatorsByView.put(view, new HashMap<>());
        }
    }

    /** Commands waiting for an animator that does not exist yet, by stack id then view. */
    private final Map<UUID, Map<AzItemAnimatorView, ArrayDeque<Queued>>> pending = new HashMap<>();

    private long lastSweepMillis;

    public static AzIdentifiableItemStackAnimatorCache getInstance() {
        return INSTANCE;
    }

    private AzIdentifiableItemStackAnimatorCache() {}

    /** Registers the {@link AzItemAnimatorView#DEFAULT default} animator for the given stack. */
    public synchronized void add(ItemStack itemStack, AzItemAnimator animator) {
        add(itemStack, AzItemAnimatorView.DEFAULT, animator);
    }

    public synchronized void add(ItemStack itemStack, AzItemAnimatorView view, AzItemAnimator animator) {
        add(itemStack.get(BLibDataComponents.AZ_ID.get()), itemStack, view, animator);
    }

    /**
     * Stores the animator under an explicit key: the stack's own id, or the per-item shared key that
     * ItemStackMixin_AzItemAnimatorCache uses for a stack that has no id (an item not in use).
     */
    public synchronized void add(@Nullable UUID uuid, ItemStack itemStack, AzItemAnimatorView view, AzItemAnimator animator) {
        if (uuid == null || animator == null) {
            return;
        }

        var now = Util.getMillis();
        var animators = animatorsByView.get(view);
        var existing = animators.get(uuid);

        // Replace a stale animator rather than keeping it (as computeIfAbsent / AzureLib's putIfAbsent would).
        // AzProvider
        // calls this when the stack has no animator or its model changed; every resource reload re-bakes models with a
        // new id, and keeping the old animator would make the provider rebuild a throwaway one every frame.
        var generation = AzBakedModelCache.getInstance().generation();

        if (existing != null && existing.animator == animator) {
            existing.lastUsedMillis = now;
            return;
        }

        // Only replace one from before the last reload. The same stack can be drawn by two renderers with different
        // models in one frame (an AzArmorRenderer body and an AzItemRenderer icon share this slot); replacing on every
        // rebuild would make them overwrite each other and reset both animations every frame.
        if (existing != null && existing.modelGeneration == generation) {
            existing.lastUsedMillis = now;
            return;
        }

        animators.put(uuid, new Entry(animator, now, generation));
        sweepIfDue(now);
        flushPending(uuid, view, animator, now);
    }

    /** @return the {@link AzItemAnimatorView#DEFAULT default} animator for the given stack id, or null. */
    public synchronized @Nullable AzItemAnimator getOrNull(UUID uuid) {
        return getOrNull(uuid, AzItemAnimatorView.DEFAULT);
    }

    /**
     * Runs {@code action} on the animator for {@code view}, or on every existing animator of the stack when
     * {@code view} is null. Views that have no animator yet are skipped.
     */
    public void forEach(@Nullable UUID uuid, @Nullable AzItemAnimatorView view, java.util.function.Consumer<AzItemAnimator> action) {
        if (uuid == null) {
            return;
        }

        if (view != null) {
            var animator = getOrNull(uuid, view);

            if (animator != null) {
                action.accept(animator);
            }

            return;
        }

        for (var each : AzItemAnimatorView.values()) {
            var animator = getOrNull(uuid, each);

            if (animator != null) {
                action.accept(animator);
            }
        }
    }

    /**
     * Runs {@code action} on the animator for {@code view} (every view when {@code view} is null), and queues it for a
     * view that has no animator yet, to run when that view's animator is {@link #add added}. A null view queues only
     * while the stack has no animator in any view.
     */
    public void dispatchOrQueue(
        @Nullable UUID uuid,
        @Nullable AzItemAnimatorView view,
        java.util.function.Consumer<AzItemAnimator> action
    ) {
        if (uuid == null) {
            return;
        }

        if (view != null) {
            dispatchOrQueueOne(uuid, view, action, true);
            return;
        }

        // Null view: queue only for a stack with no animator in any view yet. Unlike AzureLib, which queues for every
        // view without one: most items never get a FIRST_PERSON animator, so a drawn item would park copies nothing
        // claims, and item sync re-sends held loops every tick.
        var queueMissing = !hasAnyAnimator(uuid);

        for (var each : AzItemAnimatorView.values()) {
            dispatchOrQueueOne(uuid, each, action, queueMissing);
        }
    }

    private synchronized boolean hasAnyAnimator(UUID uuid) {
        for (var animators : animatorsByView.values()) {
            if (animators.containsKey(uuid)) {
                return true;
            }
        }

        return false;
    }

    private void dispatchOrQueueOne(
        UUID uuid,
        AzItemAnimatorView view,
        java.util.function.Consumer<AzItemAnimator> action,
        boolean queueIfMissing
    ) {
        AzItemAnimator animator;

        synchronized (this) {
            animator = getOrNull(uuid, view);

            if (animator == null) {
                if (!queueIfMissing) {
                    return;
                }

                var queue = pending.computeIfAbsent(uuid, $ -> new java.util.EnumMap<>(AzItemAnimatorView.class))
                    .computeIfAbsent(view, $ -> new ArrayDeque<>());

                if (queue.size() >= AzPendingDispatches.MAX_QUEUED) {
                    queue.pollFirst();
                }

                var now = Util.getMillis();
                queue.addLast(new Queued(now, action));
                // getOrNull only sweeps on a hit, so a session where queued stacks are never drawn still gets swept.
                sweepIfDue(now);
                return;
            }
        }

        // Outside the lock, like forEach: the action may look the stack's animator up again.
        action.accept(animator);
    }

    /** Hands {@code animator} everything queued for its stack and view. Called holding the lock. */
    private void flushPending(UUID uuid, AzItemAnimatorView view, AzItemAnimator animator, long now) {
        var byView = pending.get(uuid);

        if (byView == null) {
            return;
        }

        var queued = byView.remove(view);

        if (byView.isEmpty()) {
            pending.remove(uuid);
        }

        if (queued == null) {
            return;
        }

        var cutoff = now - AzPendingDispatches.EXPIRY_MILLIS;

        for (var entry : queued) {
            if (entry.queuedMillis() >= cutoff) {
                entry.action().accept(animator);
            }
        }
    }

    public synchronized @Nullable AzItemAnimator getOrNull(UUID uuid, AzItemAnimatorView view) {
        if (uuid == null) {
            return null;
        }

        var entry = animatorsByView.get(view).get(uuid);

        if (entry == null) {
            return null;
        }

        var now = Util.getMillis();
        entry.lastUsedMillis = now;
        sweepIfDue(now);

        return entry.animator;
    }

    /**
     * Drops every animator, keeping queued commands. Called when the client's world changes: each animator keeps the
     * last stack it drew, and a stack shown in an item frame keeps its frame's whole world. Animators are rebuilt on
     * the next draw.
     */
    public synchronized void clearAnimators() {
        for (var animators : animatorsByView.values()) {
            animators.clear();
        }
    }

    /** How many item animators are held right now. */
    public synchronized int size() {
        var total = 0;

        for (var animators : animatorsByView.values()) {
            total += animators.size();
        }

        return total;
    }

    private void sweepIfDue(long now) {
        if (now - lastSweepMillis < SWEEP_INTERVAL_MILLIS) {
            return;
        }

        lastSweepMillis = now;

        if (BLibDiagnosticSwitches.ITEM_ANIMATOR_EXPIRY_ENABLED) {
            var cutoff = now - BLibDiagnosticSwitches.ITEM_ANIMATOR_EXPIRY_MILLIS;
            for (var animators : animatorsByView.values()) {
                animators.values().removeIf(entry -> entry.lastUsedMillis < cutoff);
            }
        }

        // Queued commands go on their own clock and regardless of the expiry switch: unlike an animator, a command
        // that is never claimed has no reason to stay at all.
        var commandCutoff = now - AzPendingDispatches.EXPIRY_MILLIS;
        pending.values().removeIf(byView -> {
            byView.values().removeIf(queue -> {
                queue.removeIf(entry -> entry.queuedMillis() < commandCutoff);
                return queue.isEmpty();
            });
            return byView.isEmpty();
        });
    }

    private record Queued(
        long queuedMillis,
        java.util.function.Consumer<AzItemAnimator> action
    ) {}

    private static final class Entry {

        private final AzItemAnimator animator;

        private long lastUsedMillis;

        /** The model-cache reload generation this animator was created in. */
        private final int modelGeneration;

        private Entry(AzItemAnimator animator, long lastUsedMillis, int modelGeneration) {
            this.animator = animator;
            this.lastUsedMillis = lastUsedMillis;
            this.modelGeneration = modelGeneration;
        }
    }
}
