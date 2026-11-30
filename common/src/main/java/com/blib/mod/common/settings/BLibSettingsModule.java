package com.blib.mod.common.settings;

import com.blib.api.common.settings.v1.BLibSettings;
import com.blib.api.common.settings.v1.GameRuleSettings;
import com.blib.api.common.settings.v1.SettingsModule;
import com.blib.api.common.settings.v1.SettingsSection;
import com.blib.mod.common.registry.init.BLibGameRules;

import java.util.List;

/**
 * Nov 30 - BLib's own page on the settings screen ({@code /avp blib settings}): its game rules in three sections.
 * Its MY SETTINGS page (the player's blood settings) is added from client start-up, see BLibClientSettings.
 */
public final class BLibSettingsModule {

    private BLibSettingsModule() {}

    public static void register() {
        BLibSettings.register(new SettingsModule("blib", "BLIB", 40, BLibSettingsModule::server, List::of));
    }

    private static List<SettingsSection> server() {
        return List.of(
            new SettingsSection(
                "CLAIMS",
                "TERRITORY CLAIMS",
                List.of(
                    GameRuleSettings.bool(
                        BLibGameRules.TERRITORY_BUILD_PROTECTION,
                        "Build Protection",
                        "Stops players breaking and placing blocks inside land another faction has claimed, such as a hive's ground. Off lets anyone build anywhere."
                    ),
                    GameRuleSettings.bool(
                        BLibGameRules.CLAIM_MAP_OVERLAY,
                        "Claim Map Overlay",
                        "Shows claimed land on the map as a coloured overlay. Off hides it for every player."
                    ),
                    GameRuleSettings.bool(
                        BLibGameRules.CLAIM_HUD_MESSAGES,
                        "Claim Messages",
                        "Shows a message on screen when a player walks into or out of claimed land. Off keeps the screen quiet."
                    )
                )
            ),
            new SettingsSection(
                "BLOOD",
                List.of(
                    GameRuleSettings.bool(
                        BLibGameRules.ADVANCED_BLOOD,
                        "Advanced Blood",
                        "Hits spray blood that lands and stains the world. It runs, drips, pools, dries and washes away in rain or water. Wounded mobs leave trails, and weapons and footprints get bloody. Each player can turn the amount down in MY SETTINGS. Off: no blood at all."
                    )
                )
            ),
            new SettingsSection(
                "PERFORMANCE",
                "AI PERFORMANCE",
                List.of(
                    GameRuleSettings.bool(
                        BLibGameRules.GOAP_SENSING_OPTIMIZATIONS,
                        "Faster AI Sensing",
                        "Mobs remember what they sensed for the rest of a tick instead of checking again on every look. Saves server time. Only turn it off if mobs start acting on old information."
                    ),
                    GameRuleSettings.bool(
                        BLibGameRules.GOAP_FINISH_GUARANTEE,
                        "AI Cleanup Fix",
                        "Makes sure a mob always tidies up when it stops what it was doing, even when it is interrupted. Without it a mob can be left stuck half way through an action."
                    ),
                    GameRuleSettings.bool(
                        BLibGameRules.GOAP_ERROR_ISOLATION,
                        "AI Crash Guard",
                        "If a mob's AI hits an error, the error is logged once and that mob rests for a second, instead of the whole server crashing. Keep this on."
                    ),
                    GameRuleSettings.bool(
                        BLibGameRules.SENSE_CACHE_FIXES,
                        "Sense Cache Fix",
                        "Fixes two bugs where mobs could see an old or wrong list of what is around them. Off brings the old bugs back."
                    ),
                    GameRuleSettings.bool(
                        BLibGameRules.PATH_PARTIAL_BACKOFF,
                        "Partial Path Backoff",
                        "A mob that can't reach its target waits longer between path searches each time it fails. Stops a trapped mob from eating server time. Off: it searches again at once."
                    ),
                    GameRuleSettings.bool(
                        BLibGameRules.MOVE_TO_POS_RESULT_FIX,
                        "Arrival Check Fix",
                        "A mob only counts as arrived when it really got there. Off: a mob with no path at all could think it had arrived."
                    ),
                    GameRuleSettings.bool(
                        BLibGameRules.PATH_CHASE_BUDGET,
                        "Chase Path Budget",
                        "A mob chasing a far away target plans its route less often while the target moves. Close up nothing changes. Saves a lot of server time in big fights."
                    ),
                    GameRuleSettings.bool(
                        BLibGameRules.WANDER_FAILURE_PAUSE,
                        "Wander Fail Pause",
                        "A mob that found nowhere to wander stands still for two seconds before trying again, instead of trying every tick."
                    ),
                    GameRuleSettings.bool(
                        BLibGameRules.PATH_CACHE_REUSE,
                        "Path Cache Reuse",
                        "Mobs reuse what they learned about nearby blocks between path searches when nothing nearby changed. Off reads every block again each time."
                    ),
                    GameRuleSettings.bool(
                        BLibGameRules.PATH_FAILED_SEARCH_CAP,
                        "Failed Search Cap",
                        "Each repeated search for a target a mob just failed to reach gets a smaller budget. Off gives every search the full budget."
                    )
                )
            )
        );
    }
}
