package com.blib.api.common.settings.v1;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Supplier;

import com.blib.mod.BLib;

/**
 * Settings that live in a mod's own JSON config file. A change is written into the file and the mod's loader reruns,
 * leaving everything else in the file untouched. Paths are dot separated, with {@code [n]} for an array entry
 * ({@code worshippers.level_up_honor[1]}).
 */
public final class JsonFileSettings {

    private final Supplier<Path> path;

    private final Runnable reload;

    private JsonObject cached;

    private long cachedStamp = Long.MIN_VALUE;

    public JsonFileSettings(Supplier<Path> path, Runnable reload) {
        this.path = path;
        this.reload = reload;
    }

    // ------------------------------------------------------------------------------------------------ settings

    public Setting bool(String id, String name, String jsonPath, boolean defaultValue) {
        return Setting.bool(
            id,
            name,
            server -> {
                var element = read(jsonPath);
                return element != null && element.isJsonPrimitive() ? element.getAsBoolean() : defaultValue;
            },
            (server, value) -> write(jsonPath, new JsonPrimitive(value)),
            defaultValue
        );
    }

    public Setting integer(String id, String name, String jsonPath, int defaultValue) {
        return Setting.integer(
            id,
            name,
            server -> {
                var element = read(jsonPath);
                return element != null && element.isJsonPrimitive() ? (int) Math.round(element.getAsDouble()) : defaultValue;
            },
            (server, value) -> write(jsonPath, new JsonPrimitive(value)),
            defaultValue
        );
    }

    public Setting decimal(String id, String name, String jsonPath, double defaultValue) {
        return Setting.decimal(
            id,
            name,
            server -> {
                var element = read(jsonPath);
                return element != null && element.isJsonPrimitive() ? element.getAsDouble() : defaultValue;
            },
            (server, value) -> write(jsonPath, new JsonPrimitive(value)),
            defaultValue
        );
    }

    /** A JSON object of id = whole number, edited as a list. */
    public Setting map(String id, String name, String jsonPath, Supplier<Map<String, Integer>> defaults) {
        return Setting.map(
            id,
            name,
            server -> {
                var element = read(jsonPath);
                return element != null && element.isJsonObject()
                    ? numbersOnly(element.getAsJsonObject()).toString()
                    : toJson(defaults.get());
            },
            (server, value) -> {
                JsonObject parsed;

                try {
                    parsed = JsonParser.parseString(value).getAsJsonObject();
                } catch (RuntimeException exception) {
                    throw new IllegalArgumentException("That list could not be read.");
                }

                write(jsonPath, numbersOnly(parsed));
            },
            () -> toJson(defaults.get())
        );
    }

    public static String toJson(Map<String, Integer> map) {
        var json = new JsonObject();
        map.forEach(json::addProperty);
        return json.toString();
    }

    /** Keeps whole-number entries only; anything else (a {@code _comment}) is dropped from the edited copy. */
    private static JsonObject numbersOnly(JsonObject json) {
        var out = new JsonObject();

        for (var entry : json.entrySet()) {
            var value = entry.getValue();

            if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
                out.addProperty(entry.getKey(), (int) Math.round(value.getAsDouble()));
            }
        }

        return out;
    }

    // ------------------------------------------------------------------------------------------------ upgrading

    /**
     * Adds every key of {@code defaults} the file is missing, at any depth, so old configs gain new options. Existing
     * values are never changed. Blocks named in {@code lists} are added whole when missing but never filled entry by
     * entry, so a deleted entry stays deleted.
     *
     * @return whether anything was added
     */
    public static boolean fillMissing(Path file, JsonObject defaults, String... lists) {
        try {
            if (!Files.exists(file)) {
                return false;
            }

            var root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();

            if (!merge(root, defaults, "", java.util.Set.of(lists))) {
                return false;
            }

            Files.writeString(
                file,
                new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                StandardCharsets.UTF_8
            );
            BLib.LOGGER.info("[BLib] Added the new options to {} - every value already set was kept", file.getFileName());
            return true;
        } catch (Exception exception) {
            BLib.LOGGER.warn("[BLib] Could not add new options to {}: {}", file, exception.toString());
            return false;
        }
    }

    private static boolean merge(JsonObject into, JsonObject defaults, String at, java.util.Set<String> lists) {
        var changed = false;

        for (var entry : defaults.entrySet()) {
            var path = at.isEmpty() ? entry.getKey() : at + "." + entry.getKey();

            if (!into.has(entry.getKey())) {
                into.add(entry.getKey(), entry.getValue().deepCopy());
                changed = true;
            } else if (entry.getValue().isJsonObject() && into.get(entry.getKey()).isJsonObject() && !lists.contains(path)) {
                changed |= merge(into.getAsJsonObject(entry.getKey()), entry.getValue().getAsJsonObject(), path, lists);
            }
        }

        return changed;
    }

    // ------------------------------------------------------------------------------------------------ file

    /**
     * The file as last read. When the file changed on disk since the last read (someone edited it by hand while the
     * game runs), the mod's loader reruns first, so the game uses the same numbers the screen shows.
     */
    private synchronized JsonObject root() {
        var file = path.get();
        var stamp = Long.MIN_VALUE;

        try {
            stamp = stamp(file);

            if (cached == null || stamp != cachedStamp) {
                // cached is null on the first read and right after our own write (which already reran the loader).
                if (cached != null) {
                    BLib.LOGGER.info("[BLib] Settings: {} was edited outside the game; loading it again", file.getFileName());
                    reload.run();
                    // Some loaders write the file back; take the new time so that write is not seen as another edit.
                    stamp = stamp(file);
                }

                cached = stamp < 0
                    ? new JsonObject()
                    : JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
                cachedStamp = stamp;
            }
        } catch (Exception exception) {
            BLib.LOGGER.warn("[BLib] Settings: could not read {}: {}", file, exception.toString());
            cached = new JsonObject();
            // Keep the broken file's time, so it is not read and reloaded again on every row until it changes.
            cachedStamp = stamp;
        }

        return cached;
    }

    private static long stamp(Path file) throws java.io.IOException {
        return Files.exists(file) ? Files.getLastModifiedTime(file).toMillis() : -1L;
    }

    private JsonElement read(String jsonPath) {
        JsonElement at = root();

        for (var part : jsonPath.split("\\.")) {
            var name = part;
            var index = -1;
            var bracket = part.indexOf('[');

            if (bracket >= 0) {
                name = part.substring(0, bracket);
                index = Integer.parseInt(part.substring(bracket + 1, part.indexOf(']')));
            }

            if (!(at instanceof JsonObject object) || !object.has(name)) {
                return null;
            }

            at = object.get(name);

            if (index >= 0) {
                if (!(at instanceof JsonArray array) || index >= array.size()) {
                    return null;
                }

                at = array.get(index);
            }
        }

        return at;
    }

    private synchronized void write(String jsonPath, JsonElement value) {
        var file = path.get();
        JsonObject root;

        try {
            root = Files.exists(file)
                ? JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject()
                : new JsonObject();
        } catch (Exception exception) {
            throw new IllegalArgumentException("The config file could not be read, so nothing was changed.");
        }

        var parts = jsonPath.split("\\.");
        var at = root;

        for (var i = 0; i < parts.length; i++) {
            var part = parts[i];
            var last = i == parts.length - 1;
            var bracket = part.indexOf('[');

            if (bracket >= 0) {
                var name = part.substring(0, bracket);
                var index = Integer.parseInt(part.substring(bracket + 1, part.indexOf(']')));

                if (!at.has(name) || !at.get(name).isJsonArray()) {
                    at.add(name, new JsonArray());
                }

                var array = at.getAsJsonArray(name);

                while (array.size() <= index) {
                    array.add(0);
                }

                if (last) {
                    array.set(index, value);
                } else {
                    if (!array.get(index).isJsonObject()) {
                        array.set(index, new JsonObject());
                    }

                    at = array.get(index).getAsJsonObject();
                }

                continue;
            }

            if (last) {
                if (value.isJsonObject() && at.has(part) && at.get(part).isJsonObject()) {
                    // A list: keep the block's own non-number lines (its _comment), replace the entries.
                    var block = at.getAsJsonObject(part);
                    var kept = new JsonObject();

                    for (var entry : block.entrySet()) {
                        var v = entry.getValue();

                        if (!(v.isJsonPrimitive() && v.getAsJsonPrimitive().isNumber())) {
                            kept.add(entry.getKey(), v);
                        }
                    }

                    for (var entry : value.getAsJsonObject().entrySet()) {
                        kept.add(entry.getKey(), entry.getValue());
                    }

                    at.add(part, kept);
                } else {
                    at.add(part, value);
                }
            } else {
                if (!at.has(part) || !at.get(part).isJsonObject()) {
                    at.add(part, new JsonObject());
                }

                at = at.getAsJsonObject(part);
            }
        }

        try {
            Files.createDirectories(file.getParent());
            Files.writeString(
                file,
                new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                StandardCharsets.UTF_8
            );
        } catch (Exception exception) {
            throw new IllegalArgumentException("The config file could not be written.");
        }

        synchronized (this) {
            cached = null;
        }

        reload.run();
    }
}
