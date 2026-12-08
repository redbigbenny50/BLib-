package com.blib.internal.client.posteffect;

import org.jetbrains.annotations.ApiStatus;

import com.blib.internal.client.service.BLibInternalClientServices;
import com.blib.mod.BLib;

/**
 * Whether Sodium is loaded. Sodium compiles its own terrain shaders, so terrain never gets BLib's aux outputs while
 * entities still do; {@link BLibTerrainMaskFixup} repairs terrain. Cached after the first call.
 */
@ApiStatus.Internal
public final class BLibSodiumCompat {

    /**
     * Escape hatch for packs where the fixup pass misbehaves. Set {@code -Dblib.terrainMaskFixup=false} to disable it
     * and fall back to leaving terrain unclassified.
     */
    private static final String FIXUP_ENABLED_PROPERTY = "blib.terrainMaskFixup";

    private static volatile boolean checked;

    private static volatile boolean sodiumActive;

    private BLibSodiumCompat() {
        throw new UnsupportedOperationException();
    }

    public static boolean isSodiumActive() {
        if (!checked) {
            sodiumActive = BLibInternalClientServices.SODIUM_COMPAT.isSodiumActive();
            checked = true;

            if (sodiumActive) {
                BLib.LOGGER.info(
                    "[BLib] Sodium detected; terrain writes no auxiliary attachments, enabling the depth-gated terrain mask fixup."
                );
            }
        }

        return sodiumActive;
    }

    /** True when the fixup pass should run: Sodium present, no shader mod owning the pipeline, and not opted out. */
    public static boolean isTerrainMaskFixupEnabled() {
        return isSodiumActive()
            && !BLibIrisCompat.isShaderPackActive()
            && !"false".equalsIgnoreCase(System.getProperty(FIXUP_ENABLED_PROPERTY));
    }
}
