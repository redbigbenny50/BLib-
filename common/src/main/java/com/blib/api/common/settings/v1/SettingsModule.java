package com.blib.api.common.settings.v1;

import java.util.List;
import java.util.function.Supplier;

/**
 * Nov 30 - one module on the settings screen (ALIEN, HUMAN, PREDATOR, BLIB).
 * <p>
 * The sections are built the first time they are needed rather than at registration, because some (mob stats) list
 * entity types, which only exist once every mod has registered them.
 * </p>
 *
 * @param id     the word in {@code /avp <id> settings}
 * @param label  the module button text, in capitals
 * @param order  where the button sits, lowest first
 * @param server world and server settings: the SERVER tab
 * @param client this player's own settings: the MY SETTINGS tab
 */
public record SettingsModule(
    String id,
    String label,
    int order,
    Supplier<List<SettingsSection>> server,
    Supplier<List<SettingsSection>> client
) {}
