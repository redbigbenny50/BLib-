package com.blib.internal.client.posteffect;

import org.jetbrains.annotations.ApiStatus;

import com.blib.internal.client.service.BLibInternalClientServices;
import com.blib.mod.BLib;

/**
 * Loader-agnostic checks for shader-pack mods (Iris on Fabric, Oculus on NeoForge) and Veil. While a shader pack is in
 * use the pack owns the render pipeline, so BLib skips its work in the pack's own passes and draws the classification
 * in its own pass instead (BLibIrisClassificationPass); the post effects still run on that, and stand down only while
 * that pass's framebuffer isn't ready.
 * <p>
 * Whether the mod is installed is cached after the first answer so hot-path checks don't re-resolve the mod list every
 * frame; whether a pack is in use is not cached.
 */
@ApiStatus.Internal
public final class BLibIrisCompat {

    private static volatile boolean checked;

    private static volatile boolean shaderModActive;

    private static volatile boolean warnedOnce;

    private BLibIrisCompat() {
        throw new UnsupportedOperationException();
    }

    public static boolean isShaderModActive() {
        if (checked) {
            return shaderModActive;
        }

        var service = BLibInternalClientServices.IRIS_COMPAT;

        // Only cache an answer the loader can actually give. The first caller is main render target construction,
        // which on NeoForge runs before the mod list exists; caching "no" then would miss Iris for the session.
        if (!service.isDetectionReady()) {
            return false;
        }

        shaderModActive = service.isShaderModActive();
        checked = true;

        if (shaderModActive) {
            BLib.LOGGER.info("[BLib] Iris/Oculus detected; effects use BLib's own classification pass while a pack is in use.");
        }

        return shaderModActive;
    }

    // Not a static final: this class first loads during MainTarget construction, before NeoForge's ModList exists, and
    // an eager isModLoaded there crashes the boot. Answer false until the loader is ready and never cache a failure.
    private static Boolean veilLoaded;

    /** Public for the MRT write-window, which must scope its restrictions to Veil-present installs only. */
    public static boolean isVeilLoaded() {
        if (veilLoaded == null) {
            try {
                veilLoaded = com.blib.api.BLibAPI.isModLoaded("veil");
            } catch (Throwable notReadyYet) {
                return false;
            }
        }

        return veilLoaded;
    }

    /**
     * Whether a shader pack is in use right now. This is the gate everything should use. Not cached, because packs are
     * switched on and off mid-session.
     */
    public static boolean isShaderPackActive() {
        // Veil leaves vanilla's main target in place, so the normal vision path runs under it, protected by the
        // level-pass aux-write window in BLibMainTargetMRT. -Dblib.veil.native=false makes BLib stand down instead.
        // Checked first: Veil without Iris or Oculus (Sable alone) is the case the switch is for.
        if (isVeilLoaded() && "false".equals(System.getProperty("blib.veil.native"))) {
            return true;
        }

        if (!isShaderModActive()) {
            return false;
        }

        return BLibInternalClientServices.IRIS_COMPAT.isShaderPackInUse();
    }

    public static void warnDisabledOnce() {
        if (!warnedOnce && shaderModActive) {
            warnedOnce = true;
            BLib.LOGGER.warn("[BLib] Post-effect requested while a shader mod is active; effects skipped.");
        }
    }
}
