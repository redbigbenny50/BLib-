package com.blib.api.client.animation.v1.animator;

import net.minecraft.world.item.ItemDisplayContext;

/**
 * Which of an {@link net.minecraft.world.item.ItemStack ItemStack}'s animators is in use. Every stack has one
 * {@link #DEFAULT} animator unless its renderer opts into a separate {@link #FIRST_PERSON} one, so first- and
 * third-person views can play different animations. The view is tracked per thread while rendering and is
 * {@link #DEFAULT} otherwise.
 */
public enum AzItemAnimatorView {

    /**
     * The stack's main animator. Used for third person, GUI, ground, item frames, heads and every other context, and
     * for first person too unless the renderer uses a separate first-person animator.
     */
    DEFAULT,

    /**
     * The first-person animator, used for {@link ItemDisplayContext#FIRST_PERSON_LEFT_HAND} and
     * {@link ItemDisplayContext#FIRST_PERSON_RIGHT_HAND} when the renderer uses a separate first-person animator.
     */
    FIRST_PERSON;

    private static final ThreadLocal<AzItemAnimatorView> CURRENT = ThreadLocal.withInitial(() -> DEFAULT);

    /**
     * Maps a display context to a view: the first-person hand contexts go to {@link #FIRST_PERSON}, everything else to
     * {@link #DEFAULT}.
     */
    public static AzItemAnimatorView fromDisplayContext(ItemDisplayContext context) {
        return context == ItemDisplayContext.FIRST_PERSON_LEFT_HAND
            || context == ItemDisplayContext.FIRST_PERSON_RIGHT_HAND ? FIRST_PERSON : DEFAULT;
    }

    /** @return the view being rendered on this thread, or {@link #DEFAULT} when no item is rendering. */
    public static AzItemAnimatorView current() {
        return CURRENT.get();
    }

    /**
     * Makes {@code view} the current view on this thread and returns the previous one, which must be handed back to
     * {@link #restore(AzItemAnimatorView)} once rendering is done (use try/finally).
     */
    public static AzItemAnimatorView push(AzItemAnimatorView view) {
        var previous = CURRENT.get();
        CURRENT.set(view);
        return previous;
    }

    public static void restore(AzItemAnimatorView previous) {
        CURRENT.set(previous);
    }
}
