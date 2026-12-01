package com.blib.mod.common.blood;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.profiling.ProfilerFiller;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.blib.api.common.blood.v1.BloodType;
import com.blib.api.common.blood.v1.BloodTypeRegistry;
import com.blib.mod.BLib;

/**
 * Nov 26 - reads {@code data/<namespace>/blib_blood/<name>.json} into {@link BloodTypeRegistry#SERVER}. The format is
 * described on {@link BloodType}. A file that cannot be read is skipped with one log line; the rest still load.
 */
public final class BloodTypeLoader extends SimplePreparableReloadListener<Map<ResourceLocation, JsonObject>> {

    public static final String DIRECTORY = "blib_blood";

    @Override
    protected @NotNull Map<ResourceLocation, JsonObject> prepare(ResourceManager manager, @NotNull ProfilerFiller profiler) {
        var out = new LinkedHashMap<ResourceLocation, JsonObject>();
        var files = manager.listResources(DIRECTORY, path -> path.getPath().endsWith(".json"));

        for (var file : files.entrySet()) {
            var path = file.getKey().getPath();
            var id = ResourceLocation.fromNamespaceAndPath(
                file.getKey().getNamespace(),
                path.substring(DIRECTORY.length() + 1, path.length() - ".json".length())
            );

            try (var reader = file.getValue().openAsReader()) {
                JsonElement json = JsonParser.parseReader(reader);
                out.put(id, json.getAsJsonObject());
            } catch (Exception e) {
                BLib.LOGGER.warn("[BLib] Couldn't read blood type {}: {}", file.getKey(), e.getMessage());
            }
        }

        return out;
    }

    @Override
    protected void apply(Map<ResourceLocation, JsonObject> files, @NotNull ResourceManager manager, @NotNull ProfilerFiller profiler) {
        var types = new ArrayList<BloodType>();

        for (var file : files.entrySet()) {
            try {
                types.add(parse(file.getKey(), file.getValue()));
            } catch (Exception e) {
                BLib.LOGGER.warn("[BLib] Bad blood type {}: {}", file.getKey(), e.getMessage());
            }
        }

        BloodTypeRegistry.SERVER.replace(types);
        BLib.LOGGER.info("[BLib] Loaded {} blood types", types.size());
    }

    static BloodType parse(ResourceLocation id, JsonObject json) {
        var color = parseColor(GsonHelper.getAsString(json, "color", "#8E1111"));
        var dried = json.has("dried") ? parseColor(GsonHelper.getAsString(json, "dried")) : darken(color);
        var particleText = GsonHelper.getAsString(json, "particle", "");
        var particle = particleText.isEmpty() ? null : ResourceLocation.tryParse(particleText);
        var entities = new ArrayList<String>();

        for (var element : GsonHelper.getAsJsonArray(json, "entities", new com.google.gson.JsonArray())) {
            entities.add(element.getAsString());
        }

        var bleeds = GsonHelper.getAsBoolean(json, "bleeds", true);

        return new BloodType(
            id,
            color,
            dried,
            Math.max(0.0F, GsonHelper.getAsFloat(json, "amount", 1.0F)),
            bleeds,
            bleeds && GsonHelper.getAsBoolean(json, "flows", true),
            GsonHelper.getAsBoolean(json, "glow", false),
            GsonHelper.getAsBoolean(json, "acid", false),
            particle,
            Math.max(0, GsonHelper.getAsInt(json, "dry_seconds", 0)),
            GsonHelper.getAsInt(json, "priority", 0),
            List.copyOf(entities),
            bleeds ? BloodType.DamageLook.parse(GsonHelper.getAsString(json, "damage_look", "blood")) : BloodType.DamageLook.NONE
        );
    }

    static int parseColor(String text) {
        var value = text.trim();

        if (value.startsWith("#")) {
            value = value.substring(1);
        }

        return Integer.parseInt(value, 16) & 0xFFFFFF;
    }

    static int darken(int color) {
        var r = (color >> 16 & 0xFF) * 45 / 100;
        var g = (color >> 8 & 0xFF) * 45 / 100;
        var b = (color & 0xFF) * 45 / 100;
        return r << 16 | g << 8 | b;
    }
}
