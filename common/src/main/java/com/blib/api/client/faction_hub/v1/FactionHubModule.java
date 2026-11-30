package com.blib.api.client.faction_hub.v1;

import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Nov 29 - one module's page in the faction hub. [stated] "the backbone of the system is built into BLib, with the
 * per-module differences living in each module": BLib draws the frame, the tabs, the lists, the cards, the panels and
 * the planet; a module says what goes in them.
 */
public interface FactionHubModule {

    FactionHubSlot slot();

    /** {@return the big title, e.g. FACTIONS, CLANS, CULTS} */
    String title();

    /** {@return the four tab names; the first is the cards page} */
    List<String> tabs();

    /** {@return the small line under the banner, or null} */
    default @Nullable String subtitle() {
        return null;
    }

    /** {@return a 135x13 picture drawn in place of the subtitle (the predator glyphs), or null} */
    default @Nullable ResourceLocation subtitleTexture() {
        return null;
    }

    /** {@return the boxed counter under the banner (e.g. HONOR 2,850), or null} Read every frame. */
    default @Nullable String counter() {
        return null;
    }

    List<FactionHubEntry> entries();

    /** {@return the entry the player belongs to (marked in the list and on its card), or -1} */
    default int memberIndex() {
        return -1;
    }

    /** {@return the buttons under the info panel} */
    List<String> buttons();

    /**
     * {@return what the middle shows} {@code button} is the pressed info-panel button, or -1. Called every frame, so
     * keep it cheap.
     */
    FactionHubView view(int tab, int entry, int button);

    /** Called when the hub opens on this page: ask the server for anything it shows. */
    default void onOpen() {}
}
