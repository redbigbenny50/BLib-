package com.blib.api.client.event.v1;

/**
 * Fires after a {@link net.minecraft.client.gui.screens.Screen}'s {@code init()}, including on resize. Bridged from
 * Fabric's {@code ScreenEvents.AFTER_INIT} and NeoForge's {@code ScreenEvent.Init.Post}; never fires on a dedicated
 * server.
 */
public interface BLibScreenInitEvent {

    void invoke(BLibScreenInitContext ctx);
}
