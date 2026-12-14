package com.blib.api.client.shader.v1;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import com.blib.api.BLibAPI;
import com.blib.mod.BLib;

/**
 * Distant Horizons' depth texture, for post effects that must tell its far-away terrain (LODs) from sky. DH draws LODs
 * into its own target and copies only their colour into Minecraft's frame, so Minecraft's depth stays at the far plane
 * behind them and a post effect reads them as sky. DH's own depth texture says where they are.
 * <p>
 * Reached through DH's public API by reflection (DH 3.x: {@code DhApi.Delayed.renderProxy}), so DH is not a dependency.
 * Request it with {@link BLibPostEffectInput#DISTANT_HORIZONS_DEPTH}; the shader then gets
 * {@code sampler2D dhDepthTex}, which is only valid while {@link #textureId()} is positive. A pixel holds an LOD where
 * that depth differs from {@link #farDepth()}. Any failure logs once and turns the lookup off for the session.
 */
public final class BLibDistantHorizonsDepth {

    private static boolean resolved;

    private static boolean broken;

    private static Field renderProxyField;

    private static Method getRenderingApi;

    private static Method getDepthTextureGlId;

    private static Method getDepthDirection;

    private static Field resultSuccess;

    private static Field resultPayload;

    private static Field directionFarDepth;

    private BLibDistantHorizonsDepth() {
        throw new UnsupportedOperationException();
    }

    /** {@return DH's depth texture GL id this frame, or -1 when DH is absent, not ready, or not on OpenGL} */
    public static int textureId() {
        var proxy = renderProxy();

        if (proxy == null) {
            return -1;
        }

        try {
            if (!"OPEN_GL".equals(((Enum<?>) getRenderingApi.invoke(proxy)).name())) {
                return -1;
            }

            var result = getDepthTextureGlId.invoke(proxy);

            if (result == null || !resultSuccess.getBoolean(result) || !(resultPayload.get(result) instanceof Integer id)) {
                return -1;
            }

            return id > 0 ? id : -1;
        } catch (Throwable throwable) {
            disable(throwable);

            return -1;
        }
    }

    /** {@return the value DH's depth texture holds where no LOD was drawn} 1.0 for forward depth, 0.0 for reversed. */
    public static float farDepth() {
        var proxy = renderProxy();

        if (proxy == null) {
            return 1.0F;
        }

        try {
            return directionFarDepth.getFloat(getDepthDirection.invoke(proxy));
        } catch (Throwable throwable) {
            disable(throwable);

            return 1.0F;
        }
    }

    private static Object renderProxy() {
        if (broken || !resolve()) {
            return null;
        }

        try {
            // Null until DH has finished starting up.
            return renderProxyField.get(null);
        } catch (Throwable throwable) {
            disable(throwable);

            return null;
        }
    }

    /** Looked up on first use, never at startup: the loader may not be ready while the main framebuffer is built. */
    private static boolean resolve() {
        if (resolved) {
            return renderProxyField != null;
        }

        resolved = true;

        if (!BLibAPI.isModLoaded("distanthorizons")) {
            return false;
        }

        try {
            var delayed = Class.forName("com.seibel.distanthorizons.api.DhApi$Delayed");
            var proxyType = Class.forName("com.seibel.distanthorizons.api.interfaces.render.IDhApiRenderProxy");
            var resultType = Class.forName("com.seibel.distanthorizons.api.objects.DhApiResult");
            var directionType = Class.forName("com.seibel.distanthorizons.api.enums.config.EDhApiDepthDirection");

            getRenderingApi = proxyType.getMethod("getRenderingApi");
            getDepthTextureGlId = proxyType.getMethod("getDhDepthTextureGlId");
            getDepthDirection = proxyType.getMethod("getDepthDirection");
            resultSuccess = resultType.getField("success");
            resultPayload = resultType.getField("payload");
            directionFarDepth = directionType.getField("farDepth");
            renderProxyField = delayed.getField("renderProxy");

            BLib.LOGGER.info("[BLib] Distant Horizons found; post effects can read its LOD depth.");

            return true;
        } catch (Throwable throwable) {
            disable(throwable);

            return false;
        }
    }

    private static void disable(Throwable throwable) {
        if (!broken) {
            broken = true;
            renderProxyField = null;
            BLib.LOGGER.warn("[BLib] Distant Horizons depth lookup failed; LODs will read as sky in post effects.", throwable);
        }
    }
}
