package com.blib.internal.client.screen;

import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.jetbrains.annotations.Nullable;

import com.blib.internal.mixin.MixinAbstractContainerScreen_Size;

/**
 * Dec 7 - our screens always fit the window. [stated] "no gui should ever be too large it should always fit".
 * <p>
 * The gene machines are 384 to 432 units wide and 314 to 342 tall. GUI Scale 4 (what Auto picks on a 1080p screen)
 * leaves 480 x 270 units, and a 1366 x 768 laptop on 3 leaves 455 x 256, so those screens were cut off. When one of our
 * container screens does not fit, the GUI scale drops - for that screen only, while it is open - to the largest whole
 * scale it fits at, exactly as if the player had picked that scale. Text and art stay sharp (a whole scale), clicks,
 * slots and tooltips need no converting, and at most the screen looks as it does at GUI Scale 3, the scale its approved
 * mockup was made at. The player's own setting is never changed and comes back the moment the screen closes; a screen
 * that fits never changes scale at all.
 * </p>
 * Only screens from our mods (BLib, avp_alien, avp_human, avp_predator). Our non-container screens (manuals, settings,
 * faction hub, tracking PDA) already fit themselves.
 */
public final class ScreenFit {

    /** Room kept around the GUI, in units, so it never touches the window edge. */
    private static final int MARGIN = 4;

    private static final String[] OURS = { "com.blib.", "com.alien.", "com.human.", "com.predator." };

    private ScreenFit() {}

    /** The scale the player's setting asks for. */
    public static int playerScale(Minecraft minecraft) {
        return minecraft.getWindow().calculateScale(minecraft.options.guiScale().get(), minecraft.isEnforceUnicode());
    }

    /** The scale to use with {@code screen} open: {@code scale}, or the largest lower whole scale it fits at. */
    public static double scaleFor(@Nullable Screen screen, Window window, double scale) {
        if (!(screen instanceof AbstractContainerScreen<?> container) || !isOurs(screen)) {
            return scale;
        }

        var size = (MixinAbstractContainerScreen_Size) container;
        var width = size.blib$imageWidth() + MARGIN;
        var height = size.blib$imageHeight() + MARGIN;
        var fitted = Math.max(1, (int) scale);

        while (fitted > 1 && (window.getWidth() / fitted < width || window.getHeight() / fitted < height)) {
            fitted--;
        }

        return Math.min(scale, fitted);
    }

    /**
     * Puts the GUI scale right for the screen now open (or for none), re-laying the screen out if it changed. Called
     * after a screen opens and after the last one closes.
     */
    public static void apply(Minecraft minecraft) {
        var window = minecraft.getWindow();
        var wanted = scaleFor(minecraft.screen, window, playerScale(minecraft));

        if (wanted == window.getGuiScale()) {
            return;
        }

        window.setGuiScale(wanted);

        if (minecraft.screen != null) {
            minecraft.screen.resize(minecraft, window.getGuiScaledWidth(), window.getGuiScaledHeight());
        }
    }

    private static boolean isOurs(Screen screen) {
        var name = screen.getClass().getName();

        for (var prefix : OURS) {
            if (name.startsWith(prefix)) {
                return true;
            }
        }

        return false;
    }
}
