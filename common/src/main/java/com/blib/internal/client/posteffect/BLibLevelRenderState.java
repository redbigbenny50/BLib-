package com.blib.internal.client.posteffect;

import org.jetbrains.annotations.ApiStatus;
import org.joml.Matrix4f;

/**
 * Camera matrices frozen at the start of {@code LevelRenderer.renderLevel}, so post shaders can rebuild positions from
 * depth (vanilla exposes no stable inverse view). Also counts frames for the {@code frameCounter} uniform.
 */
@ApiStatus.Internal
public final class BLibLevelRenderState {

    private static final Matrix4f viewMatrix = new Matrix4f();

    private static final Matrix4f viewMatrixInverse = new Matrix4f();

    private static final Matrix4f projectionMatrix = new Matrix4f();

    private static final Matrix4f projectionMatrixInverse = new Matrix4f();

    private static int frameCounter;

    private static boolean haveView;

    private BLibLevelRenderState() {
        throw new UnsupportedOperationException();
    }

    public static void capture(Matrix4f frustumMatrix, Matrix4f levelProjectionMatrix) {
        // The level pass opens here: aux draw buffers are writable only until BLibPostEffectPipeline.run closes it
        // after the mask is consumed. See BLibMainTargetMRT.setLevelPassActive.
        com.blib.internal.client.posteffect.BLibMainTargetMRT.setLevelPassActive(true);

        viewMatrix.set(frustumMatrix);
        viewMatrixInverse.set(frustumMatrix).invert();
        projectionMatrix.set(levelProjectionMatrix);
        projectionMatrixInverse.set(levelProjectionMatrix).invert();
        haveView = true;
        frameCounter++;
    }

    public static boolean isCaptured() {
        return haveView;
    }

    public static Matrix4f viewMatrix() {
        return viewMatrix;
    }

    public static Matrix4f viewMatrixInverse() {
        return viewMatrixInverse;
    }

    public static Matrix4f projectionMatrix() {
        return projectionMatrix;
    }

    public static Matrix4f projectionMatrixInverse() {
        return projectionMatrixInverse;
    }

    public static int frameCounter() {
        return frameCounter;
    }
}
