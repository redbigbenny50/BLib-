package com.blib.api.client.event.v1;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Nov 30 - screen hooks a CLIENT initialisation can add at any time.
 * <p>
 * 🚨 <b>Why this exists.</b> [stated] "errors when they try to use the new jars": "BLib (blib) encountered an error
 * while dispatching the FMLConstructModEvent ... Attempted to register an event outside of mod's initialization window.
 * Mod State: INITIALIZED", and the same for avp_predator. The pause-menu buttons (AVP Settings, Factions) were
 * registered on the COMMON mod's postScreenInit from inside a CLIENT mod's initialisation. By then the common mod has
 * finished initialising, and BLib's event handles refuse any registration outside a mod's own initialisation window.
 * </p>
 * <p>
 * So BLib registers ONE postScreenInit listener during its own common initialisation (inside the window), and that
 * listener runs everything added here. Client code adds to this list instead, which has no window: a plain list, read
 * on the render thread when a screen opens. On a dedicated server nothing is ever added and the event never fires.
 * </p>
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
