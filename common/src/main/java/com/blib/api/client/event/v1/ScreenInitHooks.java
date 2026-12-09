package com.blib.api.client.event.v1;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Screen-init hooks client code can add at any time. Event handles reject registration after a mod's init window,
 * which has closed by client init, so BLib registers one listener during common init that runs everything added here.
 */
public final class ScreenInitHooks {

    private static final List<Consumer<BLibScreenInitContext>> HOOKS = new CopyOnWriteArrayList<>();

    private ScreenInitHooks() {}

    /**
     * Adds a hook, run every time any screen finishes its init (first open and every resize).
     *
     * @param hook the hook; it should check {@code context.screen()} itself
     */
    public static void add(Consumer<BLibScreenInitContext> hook) {
        HOOKS.add(hook);
    }

    /**
     * Runs every hook. Registered once, on BLib's own postScreenInit, in BLib's common initialisation.
     *
     * @param context the screen that has just been initialised
     */
    public static void fire(BLibScreenInitContext context) {
        for (var hook : HOOKS) {
            hook.accept(context);
        }
    }
}
