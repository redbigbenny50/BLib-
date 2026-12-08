package com.blib.internal.client.posteffect;

import org.jetbrains.annotations.ApiStatus;

/**
 * Whether a block entity is currently being rendered.
 * <p>
 * Vanilla draws block entities (chests, beds, signs, banners...) through entity render types such as
 * {@code RenderType.entityCutout}, so by shader name alone they would be classified as entities on the thermal and EM
 * views. Only when the draw happens tells them apart, as with {@link BLibSkyStage} and {@link BLibWeatherStage}.
 */
@ApiStatus.Internal
public final class BLibBlockEntityStage {

    private static boolean drawing;

    private BLibBlockEntityStage() {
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
