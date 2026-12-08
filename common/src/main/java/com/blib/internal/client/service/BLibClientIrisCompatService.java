package com.blib.internal.client.service;

import org.jetbrains.annotations.ApiStatus;

/**
 * Loader-agnostic check for "is a shader-pack mod (Iris on Fabric / Oculus on NeoForge / etc.) currently loaded?"
 * Result is consulted lazily by {@link com.blib.internal.client.posteffect.BLibIrisCompat} and cached after first call.
 */
@ApiStatus.Internal
public interface BLibClientIrisCompatService {

    boolean isShaderModActive();

    /**
     * Whether {@link #isShaderModActive()} can answer authoritatively yet.
     * <p>
     * The answer is cached, and the first caller (main render target construction) can run on NeoForge before the mod
     * list exists. Caching "no shader mod" then would leave Iris undetected for the whole session.
     */
    default boolean isDetectionReady() {
        return true;
    }

    /**
     * Whether a shader pack is loaded right now - not merely whether the mod is installed.
     * <p>
     * Iris is often installed with no pack selected, and in that state BLib's pipeline is safe to run.
     */
    default boolean isShaderPackInUse() {
        return isShaderModActive()
            && com.blib.internal.client.posteffect.BLibIrisPackProbe.isShaderPackInUse();
    }
}
