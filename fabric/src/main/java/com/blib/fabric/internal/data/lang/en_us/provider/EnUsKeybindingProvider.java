package com.blib.fabric.internal.data.lang.en_us.provider;

import net.fabricmc.fabric.api.datagen.v1.provider.FabricLanguageProvider;
import org.jetbrains.annotations.ApiStatus;

import java.util.function.Consumer;

/**
 * en_us strings for BLib's vanilla {@link net.minecraft.client.KeyMapping}s and their category. These appear in MC's
 * Controls / Keybindings menu — the category label groups all BLib bindings together.
 */
@ApiStatus.Internal
public final class EnUsKeybindingProvider {

    public static final Consumer<FabricLanguageProvider.TranslationBuilder> CONSUMER = builder -> {
        builder.add("key.categories.blib", "BLib");
        builder.add("key.blib.toggle_engine", "Toggle BLib Engine");
        // Nov 29 - the faction hub: its key, its key category, its pause-menu button and its screen title.
        builder.add("key.blib.open_faction_hub", "Open Faction Hub");
        builder.add("keybind.category.blib.factions", "Factions");
        // Dec 6 - the hide-blood key.
        builder.add("key.blib.toggle_blood", "Hide Blood");
        builder.add("keybind.category.blib.blood", "Blood");
        builder.add("menu.blib.factions", "Factions");
        // Nov 30 - the pause menu's button for the settings screen.
        builder.add("menu.blib.settings", "AVP Settings");
        builder.add("screen.blib.faction_hub", "Faction Hub");
    };

    private EnUsKeybindingProvider() {}
}
