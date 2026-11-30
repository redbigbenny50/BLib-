package com.blib.api.client.faction_hub.v1;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;
import java.util.Map;

import com.blib.api.client.input.v1.model.KeyInteractType;
import com.blib.api.client.mod.v1.BLibClientMod;

/**
 * Nov 29 - the faction hub: the one-stop screen for every module's factions, clans and cults.
 * <p>
 * Opened by a key (default U - [stated] he suggested F, but F is vanilla's swap-hands key) and by a "Factions" button
 * on the pause menu ([stated] "The faction menu should have a button to click on when you hit esc and it should have a
 * hotkey"). Both are installed by the first module that registers a page, through that module's own BLib mod, so BLib
 * itself needs no start-up change and the hub only exists when a module uses it.
 * </p>
 */
public final class FactionHub {

    private static final Map<FactionHubSlot, FactionHubModule> MODULES = new EnumMap<>(FactionHubSlot.class);

    private static boolean installed;

    /** The page last looked at this session, so the hub reopens where the player left it. */
    private static @Nullable FactionHubSlot lastSlot;

    private FactionHub() {}

    /** Registers a module's page. Call from the module's client initialisation (where its own keys are registered). */
    public static synchronized void register(BLibClientMod clientMod, FactionHubModule module) {
        MODULES.put(module.slot(), module);

        if (installed) {
            return;
        }

        installed = true;
        clientMod.registries()
            .registerKeyMapping(
                ResourceLocation.fromNamespaceAndPath("blib", "open_faction_hub"),
                "factions",
                85, // GLFW_KEY_U
                type -> {
                    var minecraft = Minecraft.getInstance();

                    if (type == KeyInteractType.PRESS && minecraft.player != null && minecraft.screen == null) {
                        open();
                    }
                }
            );
        // ⚠ Through ScreenInitHooks: a module registers its page from CLIENT init, after the common window is closed.
        com.blib.api.client.event.v1.ScreenInitHooks.add(context -> {
            if (context.screen() instanceof PauseScreen pause && pause.showsPauseMenu()) {
                context.addWidget(
                    // Nov 30 - lined up with Back to Game, clear of corner overlays (see PauseMenuButtons).
                    Button.builder(Component.translatable("menu.blib.factions"), button -> open())
                        .bounds(4, com.blib.api.client.settings.v1.PauseMenuButtons.factionsY(pause), 70, 20)
                        .build()
                );
            }
        });
    }

    public static @Nullable FactionHubModule module(FactionHubSlot slot) {
        return MODULES.get(slot);
    }

    public static void open() {
        var slot = lastSlot;

        if (slot == null || !MODULES.containsKey(slot)) {
            slot = FactionHubSlot.HUMAN;

            for (var candidate : FactionHubSlot.values()) {
                if (MODULES.containsKey(candidate)) {
                    slot = candidate;
                    break;
                }
            }
        }

        Minecraft.getInstance().setScreen(new FactionHubScreen(slot));
    }

    static void remember(FactionHubSlot slot) {
        lastSlot = slot;
    }
}
