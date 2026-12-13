package com.blib.internal.client.posteffect;

import org.jetbrains.annotations.ApiStatus;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

import com.blib.mod.BLib;

/**
 * Asks Iris (through {@code IrisApi}) whether a shader pack is loaded. The lookup is resolved once into a method handle
 * bound to the API instance, because this is asked on every shader bind; plain reflective invoke there cost thousands
 * of slow calls a frame. Any failure assumes a pack is in use, so BLib stands down.
 */
@ApiStatus.Internal
public final class BLibIrisPackProbe {

    private static final String IRIS_API_CLASS = "net.irisshaders.iris.api.v0.IrisApi";

    private static volatile boolean resolved;

    /** {@code IrisApi.getInstance().isShaderPackInUse()}, bound to the instance, typed {@code ()boolean}. */
    private static volatile MethodHandle isShaderPackInUse;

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

        var handle = isShaderPackInUse;

        if (handle == null) {
            return true;
        }

        try {
            return (boolean) handle.invokeExact();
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

            var instance = apiClass.getMethod("getInstance").invoke(null);

            var method = apiClass.getMethod("isShaderPackInUse");

            // Accessible first, so the handle lookup does no module checks beyond what reflection already allowed.
            method.setAccessible(true);

            isShaderPackInUse = MethodHandles.lookup()
                .unreflect(method)
                .bindTo(instance)
                .asType(MethodType.methodType(boolean.class));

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
