package com.blib.internal.client.posteffect;

import org.jetbrains.annotations.ApiStatus;

import java.lang.reflect.Method;

import com.blib.mod.BLib;

/**
 * Asks Iris (via reflection on {@code IrisApi}) whether a shader pack is loaded. Cached after the first attempt; any
 * failure assumes a pack is in use, so BLib stands down.
 */
@ApiStatus.Internal
public final class BLibIrisPackProbe {

    private static final String IRIS_API_CLASS = "net.irisshaders.iris.api.v0.IrisApi";

    private static volatile boolean resolved;

    private static volatile Object instance;

    private static volatile Method isShaderPackInUse;

    private BLibIrisPackProbe() {
        throw new UnsupportedOperationException();
    }

    /**
     * @return true when a shader pack is loaded. Falls back to true if Iris cannot be asked, so an unknown answer errs
     *         toward standing down.
     */
    public static boolean isShaderPackInUse() {
        if (!resolved) {
            resolve();
        }

        if (isShaderPackInUse == null || instance == null) {
            return true;
        }

        try {
            return (Boolean) isShaderPackInUse.invoke(instance);
        } catch (Throwable throwable) {
            return true;
        }
    }

    private static synchronized void resolve() {
        if (resolved) {
            return;
        }

        resolved = true;

        try {
            var apiClass = Class.forName(IRIS_API_CLASS);

            instance = apiClass.getMethod("getInstance").invoke(null);
            isShaderPackInUse = apiClass.getMethod("isShaderPackInUse");

            BLib.LOGGER.info("[BLib] Iris API found; effects will stand down only while a pack is actually in use.");
        } catch (Throwable throwable) {
            // Catch Throwable, not Exception: a mixin failure during class load surfaces as an Error, and an unrelated
            // mod's broken transformer must not become BLib's crash.
            BLib.LOGGER.warn(
                "[BLib] Iris is present but its API could not be reached ({}); effects will stand down whenever it is"
                    + " installed rather than only when a pack is in use.",
                throwable.getClass().getSimpleName()
            );
        }
    }
}
