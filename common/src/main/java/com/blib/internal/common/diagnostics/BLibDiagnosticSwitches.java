package com.blib.internal.common.diagnostics;

import org.jetbrains.annotations.ApiStatus;

/**
 * Launch-time switches for isolating a problem by turning a BLib subsystem OFF. Each is a JVM system property, read
 * once at class load, so it costs nothing per call and cannot change mid-session.
 * <p>
 * Troubleshooting only: every switch disables real behaviour and may lose data for that session, so use a throwaway
 * test world. With no property set, every switch is on.
 */
@ApiStatus.Internal
public final class BLibDiagnosticSwitches {

    /**
     * {@code -Dblib.chunkEvents=false} stops BLib's chunk load/unload/save events from firing for any listener, so
     * per-chunk BLib data (e.g. claims) is neither loaded nor saved. Level save events are unaffected. Test worlds
     * only.
     */
    public static final String CHUNK_EVENTS_PROPERTY = "blib.chunkEvents";

    public static final boolean CHUNK_EVENTS_ENABLED = !"false".equalsIgnoreCase(System.getProperty(CHUNK_EVENTS_PROPERTY));

    /**
     * {@code -Dblib.itemAnimatorExpiry=false} keeps item animators for the whole session instead of dropping them after
     * {@link #ITEM_ANIMATOR_EXPIRY_MILLIS} unused. A JVM flag because the client never receives server game rules.
     */
    public static final String ITEM_ANIMATOR_EXPIRY_PROPERTY = "blib.itemAnimatorExpiry";

    public static final boolean ITEM_ANIMATOR_EXPIRY_ENABLED = !"false".equalsIgnoreCase(
        System.getProperty(ITEM_ANIMATOR_EXPIRY_PROPERTY)
    );

    /** How long an item animator may go undrawn before it is dropped. */
    public static final long ITEM_ANIMATOR_EXPIRY_MILLIS = 30_000L;

    private BLibDiagnosticSwitches() {
        throw new UnsupportedOperationException();
    }
}
