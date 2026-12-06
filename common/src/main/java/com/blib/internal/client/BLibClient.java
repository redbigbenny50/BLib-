package com.blib.internal.client;

import org.jetbrains.annotations.ApiStatus;

import com.blib.api.client.mod.v1.BLibClientMod;
import com.blib.api.client.render.v1.dismemberment.BuiltInModelPartResolvers;
import com.blib.api.client.render.v1.dismemberment.LimbEntityRenderer;
import com.blib.mod.BLib;
import com.blib.mod.client.render.entity.TestGOAPMobRenderer;
import com.blib.mod.common.registry.init.BLibEntityTypes;

public final class BLibClient {

    @ApiStatus.Internal
    public static final BLibClientMod MOD = BLibClientMod.createFor(BLib.MOD);

    @ApiStatus.Internal
    public static void initialize() {
        MOD.initialize(BLibClient::runInitialization);
    }

    private static void runInitialization() {
        MOD.registries().registerEntityRenderer(BLibEntityTypes.DISMEMBERED_LIMB, LimbEntityRenderer::new);
        MOD.registries().registerEntityRenderer(BLibEntityTypes.TEST_GOAP_MOB, TestGOAPMobRenderer::new);
        BuiltInModelPartResolvers.register();
        // AzureLib 3.2.3 (ported Oct 31) - bone sockets follow the rendered bones on the client.
        com.blib.api.client.socket.v1.AzBoneSocketsClient.install();
        // Dec 6 - the hide-blood key: turns all blood off, or back on, for this player only. No key by default, so it
        // never clashes with another mod's; it is set in the game's Controls, under Blood.
        MOD.registries()
            .registerKeyMapping(
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("blib", "toggle_blood"),
                "blood",
                -1,
                type -> {
                    var minecraft = net.minecraft.client.Minecraft.getInstance();

                    if (
                        type == com.blib.api.client.input.v1.model.KeyInteractType.PRESS
                            && minecraft.player != null
                            && minecraft.screen == null
                    ) {
                        com.blib.mod.client.blood.BloodClient.toggleHidden();
                    }
                }
            );
        // Nov 30 - the player's own blood settings on the settings screen (MY SETTINGS).
        com.blib.api.common.settings.v1.BLibSettings.registerClient("blib", com.blib.mod.client.blood.BloodSettings::sections);
        // Nov 30 - [stated] "add a avp settings button to the esc menu screen so people with commands off worlds can
        // still easily change the config". Under the Factions button, in a world only (the pause menu, not the
        // title screen). The single-player owner may change settings with cheats off; others see them view only.
        // ⚠ Through ScreenInitHooks, not the common mod's postScreenInit: by client init that mod's window is closed.
        com.blib.api.client.event.v1.ScreenInitHooks.add(context -> {
            if (context.screen() instanceof net.minecraft.client.gui.screens.PauseScreen pause && pause.showsPauseMenu()) {
                context.addWidget(
                    net.minecraft.client.gui.components.Button.builder(
                        net.minecraft.network.chat.Component.translatable("menu.blib.settings"),
                        button -> com.blib.api.client.settings.v1.SettingsScreen.openFromPauseMenu(pause)
                    ).bounds(4, com.blib.api.client.settings.v1.PauseMenuButtons.settingsY(pause), 70, 20).build()
                );
            }
        });
    }

    @ApiStatus.Internal
    private BLibClient() {
        throw new UnsupportedOperationException();
    }
}
