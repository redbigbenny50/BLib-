package com.blib.api.client.posteffect.v1;

import com.blib.internal.client.posteffect.BLibBackgroundEntityRenderState;
import com.blib.internal.client.posteffect.BLibIrisClassificationPass;
import com.blib.internal.client.posteffect.BLibIrisCompat;
import com.blib.internal.client.posteffect.BLibMaterialIdRenderState;

/**
 * Entry point for outside code that works with BLib's post-effect framework. While a shader pack is in use, BLib skips
 * the pack's own passes and draws the classification in a pass of its own, which the post effects then read. External
 * mixins on the post-effect data path should follow the same gate: bail when {@link #isShaderModActive()} is true and
 * {@link #isClassificationPassActive()} is false.
 */
public final class BLibPostEffectFramework {

    private BLibPostEffectFramework() {
        throw new UnsupportedOperationException();
    }

    /**
     * @return {@code true} while a shader pack (Iris on Fabric, Oculus on NeoForge) is in use right now. Not cached,
     *         because packs are switched on and off mid-session; having the mod installed with no pack picked is
     *         {@code false}. Also {@code true} under Veil when {@code -Dblib.veil.native=false} tells BLib to stand
     *         down.
     */
    public static boolean isShaderModActive() {
        return BLibIrisCompat.isShaderPackActive();
    }

    /**
     * True only while BLib's own classification pass is drawing, under a shader pack.
     * <p>
     * Consumers gate their per-entity classification on {@link #isShaderModActive()}, which is right for the pack's own
     * passes but wrong for this one: the classification pass is the one place under a pack where that work is wanted.
     * Bail only when a shader mod is active and this is false.
     */
    public static boolean isClassificationPassActive() {
        return BLibIrisClassificationPass.isInsidePass();
    }

    /**
     * Starts a lane-A "background entity" scope: patched shaders flag these pixels in {@code entityMask.g} (see
     * {@link BLibBackgroundEntityRenderState}) so post-effects color them like terrain. Re-entrant; pair with
     * {@link #popBackgroundEntity()} on the render thread. Most consumers only need lane A.
     */
    public static void pushBackgroundEntity() {
        BLibBackgroundEntityRenderState.pushA();
    }

    /** Marks the end of a {@link #pushBackgroundEntity()} scope. Safe to call without a matching push (no-ops). */
    public static void popBackgroundEntity() {
        BLibBackgroundEntityRenderState.popA();
    }

    /**
     * Starts a lane-B "background entity" scope, a second independent flag, e.g. for the two halves of a vision wipe.
     * Re-entrant; pair with {@link #popBackgroundEntityB()}.
     */
    public static void pushBackgroundEntityB() {
        BLibBackgroundEntityRenderState.pushB();
    }

    /** Marks the end of a {@link #pushBackgroundEntityB()} scope. Safe to call without a matching push (no-ops). */
    public static void popBackgroundEntityB() {
        BLibBackgroundEntityRenderState.popB();
    }

    /**
     * Tags draws in this scope with an opaque material ID (0-255) in the {@code entityMaterialId} attachment. Nested
     * scopes restore the outer ID; pair with {@link #popMaterialId()} on the render thread. The value is only read when
     * the batch flushes, so call {@code BufferSource.endBatch()} around the scope for per-entity accuracy.
     */
    public static void pushMaterialId(int materialId) {
        BLibMaterialIdRenderState.push(materialId);
    }

    /** Marks the end of a {@link #pushMaterialId(int)} scope. Safe to call without a matching push (no-ops). */
    public static void popMaterialId() {
        BLibMaterialIdRenderState.pop();
    }
}
