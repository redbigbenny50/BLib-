package com.blib.internal.client.posteffect;

import org.jetbrains.annotations.ApiStatus;

/**
 * Debug switch for the Iris shader-pack work. {@code -Dblib.iris.stage2=false} stops {@link BLibIrisClassificationPass}
 * from running; on by default.
 * <p>
 * It exists to compare the same build with and without that pass while isolating faults. Delete it once it is no longer
 * needed rather than keep an untested second configuration.
 */
@ApiStatus.Internal
public final class BLibIrisStage2 {

    private static final String PROPERTY = "blib.iris.stage2";

    /**
     * Read once, so the setting can't change partway through a session.
     */
    private static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty(PROPERTY));

    private BLibIrisStage2() {
        throw new UnsupportedOperationException();
    }

    public static boolean isEnabled() {
        return ENABLED;
    }
}
