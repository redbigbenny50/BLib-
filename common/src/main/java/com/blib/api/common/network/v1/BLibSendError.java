package com.blib.api.common.network.v1;

/**
 * Why a client-to-server send failed at the BLib service layer, returned in the
 * {@link com.just.core.functional.result.Result} from
 * {@link com.blib.api.common.mod.v1.model.access.BLibNetworkAccess#sendToServer}. Sealed, with record variants, for
 * switch and {@code instanceof} patterns.
 */
public sealed interface BLibSendError {

    /**
     * No active server connection at send time — e.g. the engine workspace is open from the main menu (menu-overlay
     * mode) and a panel tried to send a fetch packet before any world is loaded. Recovery: load a world / wait for the
     * player to enter one, then re-trigger the send.
     */
    record NotConnected() implements BLibSendError {

        public static final NotConnected INSTANCE = new NotConnected();
    }
}
