package com.blib.api.common.settings.v1;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import com.blib.api.BLibAPI;
import com.blib.mod.BLib;

/**
 * Nov 30 - the settings screen's registry and its server side.
 * <p>
 * [stated] "make our own gui screen to view the config options and gamerules ... The command to bring up this gui is
 * /avp modulename settings". [stated] "One shared screen": every module registers its sections here and BLib draws one
 * screen for all of them. [stated] who may change them: "Ops and single players" - see {@link #canEdit}.
 * </p>
 * <p>
 * A setting key is {@code module:SECTION/setting}, with {@code /child} added for a row on a sub-page.
 * </p>
 * <p>
 * Changes that need a restart are kept in {@code config/blib-settings-pending.json} and written into the module's own
 * config when it next loads ({@link #applyPending}). Until then the live value is untouched.
 * </p>
 */
public final class BLibSettings {

    private static final Map<String, SettingsModule> MODULES = new ConcurrentHashMap<>();

    private static final Map<String, Supplier<List<SettingsSection>>> CLIENT_SECTIONS = new ConcurrentHashMap<>();

    private static final Map<String, List<SettingsSection>> BUILT_SERVER = new ConcurrentHashMap<>();

    private static final Map<String, List<SettingsSection>> BUILT_CLIENT = new ConcurrentHashMap<>();

    private static final String PENDING_FILE = "blib-settings-pending.json";

    @Nullable
    private static Map<String, String> pending;

    private BLibSettings() {}

    // ------------------------------------------------------------------------------------------------ registry

    public static void register(SettingsModule module) {
        MODULES.put(module.id(), module);
        BUILT_SERVER.remove(module.id());
    }

    /**
     * A module's MY SETTINGS sections. Called from client start-up only, so nothing a dedicated server loads ever names
     * a client class.
     */
    public static void registerClient(String moduleId, Supplier<List<SettingsSection>> sections) {
        CLIENT_SECTIONS.put(moduleId, sections);
        BUILT_CLIENT.remove(moduleId);
    }

    public static List<SettingsModule> modules() {
        var list = new ArrayList<>(MODULES.values());
        list.sort(Comparator.comparingInt(SettingsModule::order));
        return list;
    }

    @Nullable
    public static SettingsModule module(String id) {
        return MODULES.get(id);
    }

    public static List<SettingsSection> serverSections(String moduleId) {
        var module = MODULES.get(moduleId);

        if (module == null) {
            return List.of();
        }

        return BUILT_SERVER.computeIfAbsent(moduleId, id -> List.copyOf(module.server().get()));
    }

    public static List<SettingsSection> clientSections(String moduleId) {
        var supplier = CLIENT_SECTIONS.get(moduleId);
        var module = MODULES.get(moduleId);

        return BUILT_CLIENT.computeIfAbsent(moduleId, id -> {
            var sections = new ArrayList<SettingsSection>();

            if (module != null) {
                sections.addAll(module.client().get());
            }

            if (supplier != null) {
                sections.addAll(supplier.get());
            }

            return List.copyOf(sections);
        });
    }

    public static String key(String moduleId, SettingsSection section, Setting setting) {
        return moduleId + ":" + section.label() + "/" + setting.id();
    }

    public static String childKey(String parentKey, Setting child) {
        return parentKey + "/" + child.id();
    }

    /** {@return the setting a key names, on the server tab ({@code client} false) or MY SETTINGS} */
    @Nullable
    public static Setting find(String key, boolean client) {
        var colon = key.indexOf(':');

        if (colon < 0) {
            return null;
        }

        var moduleId = key.substring(0, colon);
        var path = key.substring(colon + 1).split("/");

        if (path.length < 2) {
            return null;
        }

        for (var section : client ? clientSections(moduleId) : serverSections(moduleId)) {
            if (!section.label().equals(path[0])) {
                continue;
            }

            for (var setting : section.settings()) {
                if (!setting.id().equals(path[1])) {
                    continue;
                }

                if (path.length == 2) {
                    return setting;
                }

                for (var child : setting.children()) {
                    if (child.id().equals(path[2])) {
                        return child;
                    }
                }
            }
        }

        return null;
    }

    // ------------------------------------------------------------------------------------------------ server

    /**
     * [stated] "Ops and single players which I think count as ops". A singleplayer world's owner only counts as an op
     * with cheats on, so the owner is let in by name: they may always change their own world.
     */
    public static boolean canEdit(ServerPlayer player) {
        return player.hasPermissions(2) || player.server.isSingleplayerOwner(player.getGameProfile());
    }

    /** Every server setting's value, as key and value lists side by side. */
    public static void snapshot(MinecraftServer server, List<String> keys, List<String> values) {
        for (var module : modules()) {
            for (var section : serverSections(module.id())) {
                for (var setting : section.settings()) {
                    var key = key(module.id(), section, setting);
                    read(server, key, setting, keys, values);

                    for (var child : setting.children()) {
                        read(server, childKey(key, child), child, keys, values);
                    }
                }
            }
        }
    }

    private static void read(MinecraftServer server, String key, Setting setting, List<String> keys, List<String> values) {
        if (!setting.hasValue()) {
            return;
        }

        try {
            keys.add(key);
            values.add(setting.get(server));
        } catch (RuntimeException exception) {
            keys.remove(keys.size() - 1);
            BLib.LOGGER.warn("[BLib] Settings: could not read {}: {}", key, exception.toString());
        }
    }

    /** {@return the changes waiting for a restart} */
    public static synchronized Map<String, String> pending() {
        if (pending == null) {
            pending = new LinkedHashMap<>();
            var path = pendingPath();

            try {
                if (Files.exists(path)) {
                    var json = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();

                    for (var entry : json.entrySet()) {
                        pending.put(entry.getKey(), entry.getValue().getAsString());
                    }
                }
            } catch (Exception exception) {
                BLib.LOGGER.warn("[BLib] Settings: could not read {}: {}", PENDING_FILE, exception.toString());
            }
        }

        return pending;
    }

    /**
     * Changes one server setting for {@code player}.
     *
     * @return {@code null} when it worked, otherwise the message to show
     */
    @Nullable
    public static synchronized String change(ServerPlayer player, String key, String value) {
        if (!canEdit(player)) {
            return "Only ops can change settings.";
        }

        var setting = find(key, false);

        if (setting == null || !setting.hasValue()) {
            return "That setting doesn't exist on this server.";
        }

        var server = player.server;

        try {
            if (setting.needsRestart()) {
                // Checked by setting it on nothing: a value the setter would refuse is refused now, not at the restart.
                validate(setting, value);
                var live = setting.get(server);

                if (same(setting, live, value)) {
                    pending().remove(key);
                } else {
                    pending().put(key, value);
                }

                savePending();
                return null;
            }

            setting.set(server, value);
            return null;
        } catch (IllegalArgumentException exception) {
            return exception.getMessage() == null ? "That value can't be used." : exception.getMessage();
        } catch (RuntimeException exception) {
            BLib.LOGGER.error("[BLib] Settings: changing {} failed", key, exception);
            return "That change failed. The server log has the details.";
        }
    }

    private static void validate(Setting setting, String value) {
        switch (setting.kind()) {
            case BOOL -> Setting.parseBool(value);
            case INT, DECIMAL -> Setting.parseNumber(value);
            case MAP -> JsonParser.parseString(value).getAsJsonObject();
            default -> {}
        }
    }

    private static boolean same(Setting setting, String a, String b) {
        try {
            return switch (setting.kind()) {
                case BOOL -> Setting.parseBool(a) == Setting.parseBool(b);
                case INT, DECIMAL -> Setting.parseNumber(a) == Setting.parseNumber(b);
                default -> a.equals(b);
            };
        } catch (RuntimeException exception) {
            return a.equals(b);
        }
    }

    /**
     * Writes every change waiting for a restart in {@code moduleId} into its live config. A module calls this right
     * after it has loaded its own config at server start, so the saved value is what the server starts on.
     */
    public static synchronized void applyPending(MinecraftServer server, String moduleId) {
        var prefix = moduleId + ":";
        var applied = false;
        var iterator = pending().entrySet().iterator();

        while (iterator.hasNext()) {
            var entry = iterator.next();

            if (!entry.getKey().startsWith(prefix)) {
                continue;
            }

            var setting = find(entry.getKey(), false);

            try {
                if (setting != null) {
                    setting.set(server, entry.getValue());
                    BLib.LOGGER.info("[BLib] Settings: applied {} = {} at start-up", entry.getKey(), entry.getValue());
                }
            } catch (RuntimeException exception) {
                BLib.LOGGER.warn("[BLib] Settings: could not apply {} = {}: {}", entry.getKey(), entry.getValue(), exception.toString());
            }

            iterator.remove();
            applied = true;
        }

        if (applied) {
            savePending();
        }
    }

    private static void savePending() {
        var json = new JsonObject();
        pending().forEach(json::addProperty);
        var path = pendingPath();

        try {
            Files.createDirectories(path.getParent());
            Files.writeString(
                path,
                new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(json),
                StandardCharsets.UTF_8
            );
        } catch (Exception exception) {
            BLib.LOGGER.warn("[BLib] Settings: could not write {}: {}", PENDING_FILE, exception.toString());
        }
    }

    private static Path pendingPath() {
        return BLibAPI.getGameDirectory().resolve("config").resolve(PENDING_FILE);
    }
}
