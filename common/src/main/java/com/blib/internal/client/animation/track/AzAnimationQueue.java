package com.blib.internal.client.animation.track;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.LinkedList;
import java.util.Queue;

import com.blib.internal.client.animation.primitive.AzQueuedAnimation;

public class AzAnimationQueue {

    private final Queue<AzQueuedAnimation> animationQueue;

    public AzAnimationQueue() {
        this.animationQueue = new LinkedList<>();
    }

    public void add(@NotNull AzQueuedAnimation queuedAnimation) {
        animationQueue.add(queuedAnimation);
    }

    public void addAll(@NotNull Collection<AzQueuedAnimation> queuedAnimations) {
        animationQueue.addAll(queuedAnimations);
    }

    public @Nullable AzQueuedAnimation peek() {
        return animationQueue.peek();
    }

    public @Nullable AzQueuedAnimation next() {
        return animationQueue.poll();
    }

    /**
     * Replaces this queue's contents with {@code other}'s, in order. Used to bring an overlay track onto the same stage
     * as its base track.
     *
     * @param other the queue to copy
     */
    public void copyFrom(AzAnimationQueue other) {
        animationQueue.clear();
        animationQueue.addAll(other.animationQueue);
    }

    public void clear() {
        animationQueue.clear();
    }

    /**
     * Drops every queued entry that is not one of {@code kept} (compared by identity).
     *
     * @param kept the entries to keep
     */
    public void retainOnly(@NotNull Collection<AzQueuedAnimation> kept) {
        if (kept.isEmpty()) {
            animationQueue.clear();
            return;
        }

        animationQueue.removeIf(queued -> {
            for (var entry : kept) {
                if (entry == queued) {
                    return false;
                }
            }

            return true;
        });
    }

    public boolean isEmpty() {
        return animationQueue.isEmpty();
    }

    public int size() {
        return animationQueue.size();
    }
}
