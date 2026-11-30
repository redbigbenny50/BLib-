package com.blib.api.client.settings.v1;

import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.network.chat.contents.TranslatableContents;

/**
 * Nov 30 - where BLib's pause menu buttons (Factions, AVP Settings) go: [stated] "lower it a bit to be lined up with
 * top button just so overlays in the corners dont hide them". Factions lines up with Back to Game, and AVP Settings
 * sits one row (24) below it, the menu's own row spacing.
 */
public final class PauseMenuButtons {

    private static final int ROW = 24;

    private PauseMenuButtons() {}

    /** {@return the top of the menu's Back to Game button, or 4 if it can't be found} */
    public static int top(PauseScreen pause) {
        var best = Integer.MAX_VALUE;

        for (var child : pause.children()) {
            if (!(child instanceof AbstractWidget widget)) {
                continue;
            }

            if (
                widget.getMessage().getContents() instanceof TranslatableContents translatable && "menu.returnToGame".equals(
                    translatable.getKey()
                )
            ) {
                return widget.getY();
            }

            // Fallback: the highest widget in the middle of the screen, which is the menu's first row.
            if (widget.getX() > 80 && widget.getY() < best) {
                best = widget.getY();
            }
        }

        return best == Integer.MAX_VALUE ? 4 : best;
    }

    public static int factionsY(PauseScreen pause) {
        return top(pause);
    }

    public static int settingsY(PauseScreen pause) {
        return top(pause) + ROW;
    }
}
