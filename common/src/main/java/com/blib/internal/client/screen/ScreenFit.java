package com.blib.internal.client.screen;

import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.jetbrains.annotations.Nullable;

import com.blib.internal.mixin.MixinAbstractContainerScreen_Size;

/**
 * Lowers the GUI scale, only while the screen is open, when a BLib/AVP container screen doesn't fit the window. The
 * player's setting is never changed.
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

    /**
     * The scale to use with {@code screen} open: {@code scale} when the screen fits, otherwise the exact scale at which
     * it fits. That is usually fractional (2.37, say), never below the largest whole scale that fits (or 1), and never
     * above {@code scale}.
     */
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

        if (fitted >= scale) {
            return scale;
        }

        // Use the exact fractional scale that fits, not the next whole step down, so a screen that misses by a few
        // units comes out only slightly smaller than its neighbours.
        var exact = Math.min(window.getWidth() / (double) width, window.getHeight() / (double) height);
        return Math.min(scale, Math.max(fitted, exact));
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
