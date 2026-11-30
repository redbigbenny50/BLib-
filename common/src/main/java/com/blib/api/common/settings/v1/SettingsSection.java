package com.blib.api.common.settings.v1;

import java.util.List;

/**
 * Nov 30 - one section on the settings screen's left list (GAME RULES, MOB STATS, RAIDS).
 *
 * @param label    the button text, in capitals; it is also the section's id
 * @param title    the heading over the rows, in capitals
 * @param settings the rows, top to bottom
 */
public record SettingsSection(
    String label,
    String title,
    List<Setting> settings
) {

    public SettingsSection(String label, List<Setting> settings) {
        this(label, label, settings);
    }
}
