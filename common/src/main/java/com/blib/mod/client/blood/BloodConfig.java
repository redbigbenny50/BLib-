package com.blib.mod.client.blood;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.Mth;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import com.blib.mod.BLib;

/**
 * Nov 26 - each player's own advanced-blood settings, in {@code config/blib-blood.json}. The server's
 * {@code advancedBlood} game rule decides whether there is any blood at all; this only decides how much of it a
 * player's own game draws, so a weaker machine can turn it down without affecting anyone else. Written with defaults
 * the first time; a value missing from the file keeps its default.
 */
public final class BloodConfig {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** Scales how many droplets every hit throws. */
    public static float amount = 1.0F;

    /** Droplets in the air at once; the oldest land early once reached. */
    public static int maxDroplets = 512;

    /** Stains kept at once; the oldest go first. */
    public static int maxStains = 3000;

    /** Stains further away than this many blocks aren't drawn. */
    public static int renderDistance = 48;

    /** Seconds a stain lasts before fading. Rain and water wash it off sooner. */
    public static int stainSeconds = 600;

    /** Seconds fresh blood takes to dry, unless the blood type sets its own. */
    public static int drySeconds = 180;

    public static boolean runs = true;

    public static boolean drips = true;

    public static boolean pools = true;

    /** A pool spreads under a creature that dies of its wounds. */
    public static boolean deathPools = true;

    public static boolean bleeding = true;

    public static boolean water = true;

    public static boolean footprints = true;

    /** How many bloody steps walking through a pool leaves. */
    public static int footprintSteps = 6;

    public static boolean weaponBlood = true;

    /** Seconds blood stays on a weapon. Water washes it off at once. */
    public static int weaponSeconds = 300;

    public static boolean vignette = true;

    public static float vignetteStrength = 1.0F;

    public static boolean sounds = true;

    public static float volume = 1.0F;

    /**
     * With Cruor installed too, leave the blood from hits to it so a hit doesn't bleed twice. Pools other mods place on
     * purpose (avp_alien's acid) still show.
     */
    public static boolean deferToCruor = true;

    /** Dec 6 - the same for Hematic, the other blood mod: with it installed too, leave the blood from hits to it. */
    public static boolean deferToHematic = true;

    /** Nov 30 - hurt mobs show blood splatter or cracks to match their health. */
    public static boolean damageLook = true;

    /**
     * Dec 6 - this player has blood switched off for themselves (the hide-blood key). Nothing is thrown away: what
     * bleeds meanwhile is kept and shown when blood is switched back on. Acid lying on the ground still shows - it
     * hurts to stand in.
     */
    public static boolean hidden;

    /** Dec 6 - a body killed by an explosion or a very heavy blow throws chunks. */
    public static boolean chunks = true;

    /**
     * Dec 6 - with a shader pack on, stains are drawn through the game's ordinary material so the pack lights and
     * shadows them. Off = BLib's own stain shader, which a pack does not light.
     */
    public static boolean packLighting = true;

    /**
     * Dec 6 - quality preset: 1 low, 2 medium, 3 high, 0 custom. A preset sets {@link #amount}, {@link #maxDroplets},
     * {@link #maxStains} and {@link #renderDistance}; changing any of those by hand makes it custom again.
     */
    public static int quality = 3;

    /** amount, droplets, stains, distance for presets 1..3. */
    private static final float[][] PRESETS = { { 0.5F, 128, 800, 24 }, { 0.8F, 256, 1500, 32 }, { 1.0F, 512, 3000, 48 } };

    private static boolean loaded;

    private BloodConfig() {}

    /** Nov 30 - reads the file again, after the settings screen changed it. */
    public static void reload() {
        loaded = false;
        ensureLoaded();
    }

    public static void ensureLoaded() {
        if (loaded) {
            return;
        }

        loaded = true;
        var path = path();

        try {
            if (Files.exists(path)) {
                read(JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject());
            }

            // Always write back, so a new setting shows up in an old file with its default.
            Files.createDirectories(path.getParent());
            Files.writeString(path, GSON.toJson(write()), StandardCharsets.UTF_8);
        } catch (Exception e) {
            BLib.LOGGER.warn("[BLib] Couldn't read {}: {} - using defaults", path, e.getMessage());
        }
    }

    /** Dec 6 - writes the values as they stand now (the hide-blood key changes one outside the settings screen). */
    public static void save() {
        var path = path();

        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, GSON.toJson(write()), StandardCharsets.UTF_8);
        } catch (Exception e) {
            BLib.LOGGER.warn("[BLib] Couldn't write {}: {}", path, e.getMessage());
        }
    }

    private static boolean matches(int preset) {
        var values = PRESETS[preset - 1];
        return Math.abs(amount - values[0]) < 0.001F
            && maxDroplets == (int) values[1]
            && maxStains == (int) values[2]
            && renderDistance == (int) values[3];
    }

    /**
     * A preset newly picked sets its four values; a preset whose values no longer match was changed by hand, so it
     * becomes custom. A file from before presets is custom unless its values happen to be a preset's.
     */
    private static void applyQuality(JsonObject json) {
        if (!json.has("quality")) {
            quality = 0;

            for (var preset = 1; preset <= PRESETS.length; preset++) {
                if (matches(preset)) {
                    quality = preset;
                }
            }

            return;
        }

        quality = Mth.clamp(GsonHelper.getAsInt(json, "quality", quality), 0, PRESETS.length);
        var applied = GsonHelper.getAsInt(json, "quality_applied", -1);

        if (quality == 0) {
            return;
        }

        if (quality != applied) {
            var values = PRESETS[quality - 1];
            amount = values[0];
            maxDroplets = (int) values[1];
            maxStains = (int) values[2];
            renderDistance = (int) values[3];
        } else if (!matches(quality)) {
            quality = 0;
        }
    }

    private static Path path() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("config").resolve("blib-blood.json");
    }

    private static void read(JsonObject json) {
        amount = Mth.clamp(GsonHelper.getAsFloat(json, "amount", amount), 0.0F, 10.0F);
        maxDroplets = Mth.clamp(GsonHelper.getAsInt(json, "max_droplets", maxDroplets), 32, 8192);
        maxStains = Mth.clamp(GsonHelper.getAsInt(json, "max_stains", maxStains), 64, 50000);
        renderDistance = Mth.clamp(GsonHelper.getAsInt(json, "render_distance", renderDistance), 8, 256);
        stainSeconds = Mth.clamp(GsonHelper.getAsInt(json, "stain_seconds", stainSeconds), 10, 86400);
        drySeconds = Mth.clamp(GsonHelper.getAsInt(json, "dry_seconds", drySeconds), 5, 3600);
        runs = GsonHelper.getAsBoolean(json, "runs", runs);
        drips = GsonHelper.getAsBoolean(json, "drips", drips);
        pools = GsonHelper.getAsBoolean(json, "pools", pools);
        deathPools = GsonHelper.getAsBoolean(json, "death_pools", deathPools);
        bleeding = GsonHelper.getAsBoolean(json, "bleeding", bleeding);
        water = GsonHelper.getAsBoolean(json, "water", water);
        footprints = GsonHelper.getAsBoolean(json, "footprints", footprints);
        footprintSteps = Mth.clamp(GsonHelper.getAsInt(json, "footprint_steps", footprintSteps), 1, 40);
        weaponBlood = GsonHelper.getAsBoolean(json, "weapon_blood", weaponBlood);
        weaponSeconds = Mth.clamp(GsonHelper.getAsInt(json, "weapon_seconds", weaponSeconds), 5, 86400);
        vignette = GsonHelper.getAsBoolean(json, "vignette", vignette);
        vignetteStrength = Mth.clamp(GsonHelper.getAsFloat(json, "vignette_strength", vignetteStrength), 0.0F, 2.0F);
        sounds = GsonHelper.getAsBoolean(json, "sounds", sounds);
        volume = Mth.clamp(GsonHelper.getAsFloat(json, "volume", volume), 0.0F, 2.0F);
        deferToCruor = GsonHelper.getAsBoolean(json, "defer_to_cruor", deferToCruor);
        deferToHematic = GsonHelper.getAsBoolean(json, "defer_to_hematic", deferToHematic);
        damageLook = GsonHelper.getAsBoolean(json, "damage_look", damageLook);
        hidden = GsonHelper.getAsBoolean(json, "hidden", hidden);
        chunks = GsonHelper.getAsBoolean(json, "chunks", chunks);
        packLighting = GsonHelper.getAsBoolean(json, "pack_lighting", packLighting);
        applyQuality(json);
    }

    private static JsonObject write() {
        var json = new JsonObject();
        json.addProperty("amount", amount);
        json.addProperty("max_droplets", maxDroplets);
        json.addProperty("max_stains", maxStains);
        json.addProperty("render_distance", renderDistance);
        json.addProperty("stain_seconds", stainSeconds);
        json.addProperty("dry_seconds", drySeconds);
        json.addProperty("runs", runs);
        json.addProperty("drips", drips);
        json.addProperty("pools", pools);
        json.addProperty("death_pools", deathPools);
        json.addProperty("bleeding", bleeding);
        json.addProperty("water", water);
        json.addProperty("footprints", footprints);
        json.addProperty("footprint_steps", footprintSteps);
        json.addProperty("weapon_blood", weaponBlood);
        json.addProperty("weapon_seconds", weaponSeconds);
        json.addProperty("vignette", vignette);
        json.addProperty("vignette_strength", vignetteStrength);
        json.addProperty("sounds", sounds);
        json.addProperty("volume", volume);
        json.addProperty("defer_to_cruor", deferToCruor);
        json.addProperty("defer_to_hematic", deferToHematic);
        json.addProperty("damage_look", damageLook);
        json.addProperty("hidden", hidden);
        json.addProperty("chunks", chunks);
        json.addProperty("pack_lighting", packLighting);
        json.addProperty("quality", quality);
        json.addProperty("quality_applied", quality);
        return json;
    }
}
