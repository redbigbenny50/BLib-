package com.blib.internal.client.posteffect;

import org.jetbrains.annotations.ApiStatus;

/**
 * Whether vanilla's rain/snow pass is drawing. Weather uses the particle shader (which reads warm), so while this is
 * set it is treated as an unpatched overlay and whatever is behind the drops keeps its classification.
 */
@ApiStatus.Internal
public final class BLibWeatherStage {

    private static boolean drawing;

    private BLibWeatherStage() {
        throw new UnsupportedOperationException();
    }

    public static void begin() {
        drawing = true;
    }

    public static void end() {
        drawing = false;
    }

    public static boolean isDrawing() {
        return drawing;
    }
}
