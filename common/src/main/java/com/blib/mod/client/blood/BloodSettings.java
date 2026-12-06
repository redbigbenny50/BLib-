package com.blib.mod.client.blood;

import java.util.List;

import com.blib.api.BLibAPI;
import com.blib.api.common.settings.v1.JsonFileSettings;
import com.blib.api.common.settings.v1.SettingsSection;

/**
 * Nov 30 - the player's own blood settings ({@code config/blib-blood.json}) on the settings screen's MY SETTINGS tab.
 * The server's advancedBlood game rule still decides whether there is blood at all.
 */
public final class BloodSettings {

    private static final JsonFileSettings FILE = new JsonFileSettings(
        () -> BLibAPI.getGameDirectory().resolve("config").resolve("blib-blood.json"),
        BloodConfig::reload
    );

    private BloodSettings() {}

    public static List<SettingsSection> sections() {
        return List.of(
            new SettingsSection(
                "BLOOD",
                "MY BLOOD",
                List.of(
                    FILE.bool("hidden", "Hide Blood", "hidden", false)
                        .describe(
                            "Turns all blood off for you only. The Hide Blood key does the same. Acid on the ground still shows, because it hurts to stand in."
                        ),
                    FILE.integer("quality", "Quality", "quality", 3)
                        .range(0, 3)
                        .step(1)
                        .describe(
                            "1 is Low, 2 is Medium, 3 is High. Picking one sets Blood Amount, Max Droplets, Max Stains and Draw Distance for you. It goes back to 0, Custom, when you change one of those yourself."
                        ),
                    FILE.decimal("amount", "Blood Amount", "amount", 1.0)
                        .range(0, 10)
                        .step(0.1)
                        .describe("How much blood every hit throws. 1 is normal, 0.5 is half, 2 is double."),
                    FILE.integer("max_droplets", "Max Droplets", "max_droplets", 512)
                        .range(32, 8192)
                        .step(32)
                        .describe(
                            "How many drops can be in the air at once. When it is reached the oldest drops land early. Lower it if big fights slow your game."
                        ),
                    FILE.integer("max_stains", "Max Stains", "max_stains", 3000)
                        .range(64, 50000)
                        .step(100)
                        .describe(
                            "How many stains are kept at once. The oldest fade first. Lower it if your game slows down near a lot of blood."
                        ),
                    FILE.integer("render_distance", "Draw Distance", "render_distance", 48)
                        .range(8, 256)
                        .step(8)
                        .describe("Stains further away than this many blocks are not drawn."),
                    FILE.integer("stain_seconds", "Stain Time", "stain_seconds", 600)
                        .range(10, 86400)
                        .step(30)
                        .describe("Seconds a stain lasts before it fades. Rain and water wash it off sooner."),
                    FILE.integer("dry_seconds", "Dry Time", "dry_seconds", 180)
                        .range(5, 3600)
                        .step(5)
                        .describe("Seconds fresh blood takes to dry and darken, unless that kind of blood sets its own time."),
                    FILE.bool("runs", "Runs", "runs", true).describe("Blood on walls runs down them."),
                    FILE.bool("drips", "Drips", "drips", true).describe("Blood on ceilings and ledges drips down."),
                    FILE.bool("pools", "Pools", "pools", true).describe("Heavy bleeding gathers into pools on the floor."),
                    FILE.bool("death_pools", "Death Pools", "death_pools", true)
                        .describe("A pool spreads under a creature that dies of its wounds."),
                    FILE.bool("bleeding", "Bleeding Trails", "bleeding", true)
                        .describe("Badly wounded mobs leave a trail of drops behind them."),
                    FILE.bool("water", "Water Washes", "water", true).describe("Water and rain wash blood away."),
                    FILE.bool("footprints", "Footprints", "footprints", true).describe("Walking through a pool leaves bloody footprints."),
                    FILE.integer("footprint_steps", "Footprint Steps", "footprint_steps", 6)
                        .range(1, 40)
                        .step(1)
                        .describe("How many bloody steps walking through a pool leaves."),
                    FILE.bool("chunks", "Chunks", "chunks", true)
                        .describe("A body killed by an explosion or a very heavy blow throws chunks."),
                    FILE.bool("pack_lighting", "Shader Pack Lighting", "pack_lighting", true)
                        .describe(
                            "With a shader pack on, stains are drawn so the pack lights and shadows them. Fresh blood loses its wet shine. Turn it off if stains look wrong with your pack."
                        ),
                    FILE.bool("damage_look", "Hurt Look", "damage_look", true)
                        .describe("Hurt mobs show blood, or cracks in their shell, to match how hurt they are. It clears as they heal."),
                    FILE.bool("weapon_blood", "Bloody Weapons", "weapon_blood", true)
                        .describe("Weapons that hit something get blood on them."),
                    FILE.integer("weapon_seconds", "Weapon Blood Time", "weapon_seconds", 300)
                        .range(5, 86400)
                        .step(5)
                        .describe("Seconds blood stays on a weapon. Water washes it off at once."),
                    FILE.bool("vignette", "Hurt Vignette", "vignette", true).describe("A red edge on your screen when you are bleeding."),
                    FILE.decimal("vignette_strength", "Vignette Strength", "vignette_strength", 1.0)
                        .range(0, 2)
                        .step(0.1)
                        .describe("How strong the red edge is. 1 is normal, 0 is none, 2 is double."),
                    FILE.bool("sounds", "Blood Sounds", "sounds", true).describe("Splashes and drips make sounds."),
                    FILE.decimal("volume", "Blood Volume", "volume", 1.0)
                        .range(0, 2)
                        .step(0.1)
                        .describe("How loud blood sounds are. 1 is normal."),
                    FILE.bool("defer_to_cruor", "Leave Hits To Cruor", "defer_to_cruor", true)
                        .describe(
                            "With the Cruor mod installed too, Cruor draws the blood from hits so a hit does not bleed twice. Pools other mods place on purpose, like acid, still show. Does nothing without Cruor."
                        ),
                    FILE.bool("defer_to_hematic", "Leave Hits To Hematic", "defer_to_hematic", true)
                        .describe(
                            "With the Hematic mod installed too, Hematic draws the blood from hits so a hit does not bleed twice. Pools other mods place on purpose, like acid, still show. Does nothing without Hematic."
                        )
                )
            )
        );
    }
}
