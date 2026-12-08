package com.blib.internal.client.posteffect;

import org.jetbrains.annotations.ApiStatus;

/**
 * Whether the sky stage is currently drawing.
 * <p>
 * Vanilla uses {@code position_tex_color} both for the void plane and sunrise/sunset gradient during the sky stage and
 * for the full-screen underwater overlay later in the frame. During the sky stage the shader must zero the auxiliary
 * attachments, or driver garbage leaks into them; afterwards it must leave them alone, or the overlay wipes the
 * classification of everything underwater. The shader name is the same, so only the timing tells them apart.
 */
@ApiStatus.Internal
public final class BLibSkyStage {

    private static boolean drawing;

    private BLibSkyStage() {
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
