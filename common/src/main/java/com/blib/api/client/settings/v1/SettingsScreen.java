package com.blib.api.client.settings.v1;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.blib.api.client.faction_hub.v1.FactionHubPalette;
import com.blib.api.common.settings.v1.BLibSettings;
import com.blib.api.common.settings.v1.Setting;
import com.blib.api.common.settings.v1.SettingsSection;
import com.blib.mod.BLib;
import com.blib.mod.common.network.packet.C2SSettingsPayload;
import com.blib.mod.common.network.packet.S2CSettingsPayload;

/**
 * The settings screen, opened by {@code /avp <module> settings}, the mod list Config button and the pause menu. Fixed
 * 480x240 layout in the faction hub's palette, shrunk evenly only in small windows; text stays vanilla size and
 * run-time names are cut with ".." as a last resort. SERVER rows show values sent by BLibSettingsServer (none from the
 * main menu); MY SETTINGS rows are the player's own files.
 */
public class SettingsScreen extends Screen {

    public static final int W = 480;

    public static final int H = 240;

    private static final FactionHubPalette P = FactionHubPalette.PROMETHEUS;

    /** Colour of the reset-all button. */
    private static final int RED = 0xFFE0473F;

    private static final int RED_DIM = 0xFF5C1714;

    private static final int LIST_ROWS = 6;

    private static final int ROWS = 11;

    private static final int RX0 = 348;

    private static final int RX1 = 475;

    private static final int KEY_Q = 81;

    private static final int KEY_E = 69;

    private static final int KEY_ESCAPE = 256;

    private static final int KEY_ENTER = 257;

    private static final int KEY_KP_ENTER = 335;

    private static final int KEY_BACKSPACE = 259;

    private static final int KEY_UP = 265;

    private static final int KEY_DOWN = 264;

    private static final String[] TABS = { "SERVER", "MY SETTINGS", "SEARCH" };

    // ------------------------------------------------------------------------------------------------ server data

    /** The last values the server sent; kept so a screen opened again shows them at once. */
    private static final Map<String, String> SERVER_VALUES = new HashMap<>();

    private static final Map<String, String> PENDING = new HashMap<>();

    private static boolean haveServer;

    private static boolean canEdit;

    // ------------------------------------------------------------------------------------------------ state

    @Nullable
    private final Screen parent;

    private final Map<String, String> clientValues = new HashMap<>();

    private int tab;

    private String moduleId;

    private int section;

    private int sectionTop;

    private int rowTop;

    private int selected;

    /** A GROUP or MAP row's own page, or null on a section page. */
    @Nullable
    private Row page;

    private int panelScroll;

    private int panelLines;

    private int panelFit;

    @Nullable
    private String typingKey;

    private String typing = "";

    private String query = "";

    private String message = "";

    private long messageUntil;

    private long resetArmedUntil;

    private float scale = 1.0F;

    private float originX;

    private float originY;

    @Nullable
    private GuiGraphics graphics;

    private List<Row> rows = List.of();

    /** What the current rows were built from; render only rebuilds them when this changes. */
    @Nullable
    private RowsKey rowsKey;

    /** Parsed MAP values by their JSON text, so drawing a list doesn't re-parse it every frame. */
    private final Map<String, Map<String, Integer>> parsedMaps = new HashMap<>();

    private record RowsKey(
        String moduleId,
        int tab,
        int section,
        @Nullable Row page,
        String query,
        @Nullable String pageJson
    ) {}

    /** One row on screen. {@code entry} is set for an entry of a list page. */
    private record Row(
        String key,
        Setting setting,
        boolean client,
        String name,
        @Nullable String entry,
        @Nullable String foundIn,
        @Nullable String sectionLabel
    ) {}

    public SettingsScreen(String moduleId, @Nullable Screen parent) {
        super(Component.literal("Settings"));
        this.parent = parent;
        this.moduleId = BLibSettings.module(moduleId) != null || BLibSettings.modules().isEmpty()
            ? moduleId
            : BLibSettings.modules().get(0).id();
        lastModule = this.moduleId;
        readClientValues();
    }

    // ------------------------------------------------------------------------------------------------ opening

    /** For each module's Config button in the mod list. In a world it asks the server for the values first. */
    public static Screen forConfigButton(String moduleId, @Nullable Screen parent) {
        var minecraft = Minecraft.getInstance();

        // Whatever a previous world sent is dropped; in a world the server's answer fills it in a moment later.
        haveServer = false;
        SERVER_VALUES.clear();
        PENDING.clear();

        if (minecraft.getConnection() != null) {
            BLib.MOD.networking().sendToServer(new C2SSettingsPayload("", moduleId));
        }

        return new SettingsScreen(moduleId, parent);
    }

    /** The module last looked at, so the pause menu button reopens it there. */
    private static String lastModule = "alien";

    /** The pause menu's AVP Settings button. Escape goes back to the pause menu. */
    public static void openFromPauseMenu(Screen pauseMenu) {
        Minecraft.getInstance().setScreen(forConfigButton(lastModule, pauseMenu));
    }

    /** The server's answer: open the screen, or give an open one its new values. */
    public static void onPayload(S2CSettingsPayload payload) {
        var minecraft = Minecraft.getInstance();
        minecraft.execute(() -> {
            SERVER_VALUES.clear();
            PENDING.clear();

            for (var i = 0; i < payload.keys().size() && i < payload.values().size(); i++) {
                SERVER_VALUES.put(payload.keys().get(i), payload.values().get(i));
            }

            for (var i = 0; i < payload.pendingKeys().size() && i < payload.pendingValues().size(); i++) {
                PENDING.put(payload.pendingKeys().get(i), payload.pendingValues().get(i));
            }

            haveServer = true;
            canEdit = payload.canEdit();

            if (payload.open()) {
                minecraft.setScreen(new SettingsScreen(payload.module(), null));
            } else if (minecraft.screen instanceof SettingsScreen screen && !payload.message().isEmpty()) {
                screen.say(payload.message());
            }
        });
    }

    @Override
    protected void init() {
        scale = Math.min(1.0F, Math.min(width / (float) W, height / (float) H));
        originX = (width - W * scale) / 2.0F;
        originY = (height - H * scale) / 2.0F;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    // ------------------------------------------------------------------------------------------------ data

    private List<SettingsSection> sections() {
        return tab == 1 ? BLibSettings.clientSections(moduleId) : BLibSettings.serverSections(moduleId);
    }

    @Nullable
    private SettingsSection currentSection() {
        var list = sections();
        return list.isEmpty() ? null : list.get(Math.min(section, list.size() - 1));
    }

    private void readClientValues() {
        clientValues.clear();

        for (var module : BLibSettings.modules()) {
            for (var s : BLibSettings.clientSections(module.id())) {
                for (var setting : s.settings()) {
                    var key = BLibSettings.key(module.id(), s, setting);
                    readClient(key, setting);

                    for (var child : setting.children()) {
                        readClient(BLibSettings.childKey(key, child), child);
                    }
                }
            }
        }
    }

    private void readClient(String key, Setting setting) {
        if (!setting.hasValue()) {
            return;
        }

        try {
            clientValues.put(key, setting.get(null));
        } catch (RuntimeException exception) {
            BLib.LOGGER.warn("[BLib] Settings: could not read {}: {}", key, exception.toString());
        }
    }

    /** {@return what the row shows: a waiting change first, then the live value; null when unknown} */
    @Nullable
    private String valueOf(Row row) {
        if (row.entry() != null) {
            var value = mapView(row.key(), row.client()).get(row.entry());
            return value == null ? null : Integer.toString(value);
        }

        return rawValue(row.key(), row.client());
    }

    @Nullable
    private String rawValue(String key, boolean client) {
        if (client) {
            return clientValues.get(key);
        }

        var pending = PENDING.get(key);
        return pending != null ? pending : SERVER_VALUES.get(key);
    }

    /** A copy the caller may change. */
    private Map<String, Integer> mapOf(String key, boolean client) {
        return new LinkedHashMap<>(mapView(key, client));
    }

    /** Read-only and cached by the stored JSON; use {@link #mapOf} to change it. */
    private Map<String, Integer> mapView(String key, boolean client) {
        return viewOf(rawValue(key, client));
    }

    private Map<String, Integer> viewOf(@Nullable String json) {
        if (json == null || json.isEmpty()) {
            return Map.of();
        }

        var cached = parsedMaps.get(json);

        if (cached == null) {
            if (parsedMaps.size() >= 64) {
                parsedMaps.clear();
            }

            cached = java.util.Collections.unmodifiableMap(parseMap(json));
            parsedMaps.put(json, cached);
        }

        return cached;
    }

    private static Map<String, Integer> parseMap(@Nullable String json) {
        var map = new LinkedHashMap<String, Integer>();

        if (json == null || json.isEmpty()) {
            return map;
        }

        try {
            for (var entry : JsonParser.parseString(json).getAsJsonObject().entrySet()) {
                map.put(entry.getKey(), entry.getValue().getAsInt());
            }
        } catch (RuntimeException ignored) {
            // An unreadable list shows as empty.
        }

        return map;
    }

    private static String mapJson(Map<String, Integer> map) {
        var json = new JsonObject();
        map.forEach(json::addProperty);
        return json.toString();
    }

    private boolean editable(Row row) {
        return row.client() || (haveServer && canEdit);
    }

    private boolean changed(Row row) {
        var setting = row.setting();

        if (row.entry() != null) {
            var defaults = viewOf(setting.defaultValue());
            var value = mapView(row.key(), row.client()).get(row.entry());
            return value == null || !value.equals(defaults.get(row.entry()));
        }

        if (setting.kind() == Setting.Kind.GROUP) {
            for (var child : setting.children()) {
                var value = rawValue(BLibSettings.childKey(row.key(), child), row.client());

                if (value != null && !same(child, value, child.defaultValue())) {
                    return true;
                }
            }

            return false;
        }

        var value = rawValue(row.key(), row.client());
        return value != null && !same(setting, value, setting.defaultValue());
    }

    private boolean same(Setting setting, String a, String b) {
        try {
            return switch (setting.kind()) {
                case BOOL -> Setting.parseBool(a) == Setting.parseBool(b);
                case INT, DECIMAL -> Math.abs(Setting.parseNumber(a) - Setting.parseNumber(b)) < 1.0E-9;
                case MAP -> viewOf(a).equals(viewOf(b));
                default -> a.equals(b);
            };
        } catch (RuntimeException exception) {
            return a.equals(b);
        }
    }

    /** Sends or writes a change. */
    private void change(Row row, String value) {
        if (!editable(row)) {
            return;
        }

        var key = row.key();
        var setting = row.setting();

        if (row.entry() != null) {
            var map = mapOf(key, row.client());
            map.put(row.entry(), (int) Math.max(0, Math.round(Setting.parseNumber(value))));
            value = mapJson(map);
        }

        if (row.client()) {
            try {
                setting.set(null, value);
            } catch (IllegalArgumentException exception) {
                say(exception.getMessage() == null ? "That value can't be used." : exception.getMessage());
            } catch (RuntimeException exception) {
                BLib.LOGGER.error("[BLib] Settings: changing {} failed", key, exception);
                say("That change failed. The log has the details.");
            }

            readClientValues();
            return;
        }

        // Shown at once; the server's answer replaces it a moment later.
        if (setting.needsRestart()) {
            PENDING.put(key, value);
        } else {
            SERVER_VALUES.put(key, value);
        }

        BLib.MOD.networking().sendToServer(new C2SSettingsPayload(key, value));
    }

    private void setMap(Row row, Map<String, Integer> map) {
        var json = mapJson(map);

        if (row.client()) {
            try {
                row.setting().set(null, json);
            } catch (RuntimeException exception) {
                say("That change failed.");
            }

            readClientValues();
            return;
        }

        SERVER_VALUES.put(row.key(), json);
        BLib.MOD.networking().sendToServer(new C2SSettingsPayload(row.key(), json));
    }

    private void say(String text) {
        message = text;
        messageUntil = System.currentTimeMillis() + 6000L;
    }

    // ------------------------------------------------------------------------------------------------ rows

    private void buildRows() {
        var pageJson = page != null && page.setting().kind() == Setting.Kind.MAP ? rawValue(page.key(), page.client()) : null;
        var key = new RowsKey(moduleId, tab, section, page, query, pageJson);

        if (!key.equals(rowsKey)) {
            rowsKey = key;
            rows = collectRows();
        }

        selected = Math.max(0, Math.min(selected, rows.size() - 1));
        rowTop = Math.max(0, Math.min(rowTop, Math.max(0, rows.size() - ROWS)));
    }

    private List<Row> collectRows() {
        var list = new ArrayList<Row>();

        if (tab == 2) {
            search(list);
        } else if (page != null) {
            if (page.setting().kind() == Setting.Kind.GROUP) {
                for (var child : page.setting().children()) {
                    list.add(
                        new Row(
                            BLibSettings.childKey(page.key(), child),
                            child,
                            page.client(),
                            child.name(),
                            null,
                            null,
                            page.sectionLabel()
                        )
                    );
                }
            } else {
                for (var id : mapView(page.key(), page.client()).keySet()) {
                    list.add(new Row(page.key(), page.setting(), page.client(), entryName(id), id, null, page.sectionLabel()));
                }
            }
        } else {
            var s = currentSection();

            if (s != null) {
                for (var setting : s.settings()) {
                    list.add(new Row(BLibSettings.key(moduleId, s, setting), setting, tab == 1, setting.name(), null, null, s.label()));
                }
            }
        }

        return list;
    }

    /** Search across every module and both tabs. Name matches first, then description-only matches. */
    private void search(List<Row> out) {
        var words = query.trim().toLowerCase(Locale.ROOT);

        if (words.isEmpty()) {
            return;
        }

        var byName = new ArrayList<Row>();
        var byText = new ArrayList<Row>();

        for (var module : BLibSettings.modules()) {
            for (var client = 0; client < 2; client++) {
                var list = client == 1 ? BLibSettings.clientSections(module.id()) : BLibSettings.serverSections(module.id());

                for (var s : list) {
                    for (var setting : s.settings()) {
                        var key = BLibSettings.key(module.id(), s, setting);
                        var where = module.label() + " / " + s.label() + (client == 1 ? " (MY SETTINGS)" : "");
                        match(words, new Row(key, setting, client == 1, setting.name(), null, where, s.label()), setting, byName, byText);

                        for (var child : setting.children()) {
                            var name = setting.name() + " " + child.name();
                            match(
                                words,
                                new Row(
                                    BLibSettings.childKey(key, child),
                                    child,
                                    client == 1,
                                    name,
                                    null,
                                    where + " / " + setting.name().toUpperCase(Locale.ROOT),
                                    s.label()
                                ),
                                child,
                                byName,
                                byText
                            );
                        }
                    }
                }
            }
        }

        out.addAll(byName);
        out.addAll(byText);
    }

    private static void match(String words, Row row, Setting setting, List<Row> byName, List<Row> byText) {
        var name = (row.name() + " " + setting.title()).toLowerCase(Locale.ROOT);

        if (name.contains(words)) {
            byName.add(row);
            return;
        }

        var text = setting.description().toLowerCase(Locale.ROOT);

        for (var info : setting.infoLines()) {
            text += " " + info[1].toLowerCase(Locale.ROOT);
        }

        if (text.contains(words)) {
            byText.add(row);
        }
    }

    /** "minecraft:adventure/kill_a_mob" reads "Kill a Mob". */
    private static String entryName(String id) {
        var name = id;
        var cut = Math.max(name.lastIndexOf('/'), name.lastIndexOf(':'));
        name = name.substring(cut + 1).replace('_', ' ').trim();
        var out = new StringBuilder();
        var first = true;

        for (var word : name.split(" +")) {
            if (word.isEmpty()) {
                continue;
            }

            var small = !first && List.of("a", "an", "the", "of", "to", "in", "on", "with", "for", "and", "or").contains(word);
            out.append(first ? "" : " ").append(small ? word : Character.toUpperCase(word.charAt(0)) + word.substring(1));
            first = false;
        }

        return out.toString();
    }

    // ------------------------------------------------------------------------------------------------ drawing helpers

    private int tw(String s) {
        return s.isEmpty() ? 0 : font.width(s) - 1;
    }

    private void fill(int x0, int y0, int x1, int y1, int color) {
        graphics.fill(x0, y0, x1 + 1, y1 + 1, color);
    }

    private void line(int x0, int y0, int x1, int y1, int color) {
        fill(Math.min(x0, x1), Math.min(y0, y1), Math.max(x0, x1), Math.max(y0, y1), color);
    }

    private void box(int x0, int y0, int x1, int y1, int outline, @Nullable Integer inside) {
        if (inside != null) {
            fill(x0, y0, x1, y1, inside);
        }

        line(x0, y0, x1, y0, outline);
        line(x0, y1, x1, y1, outline);
        line(x0, y0, x0, y1, outline);
        line(x1, y0, x1, y1, outline);
    }

    private void text(int x, int y, String s, int color) {
        graphics.drawString(font, s, x, y, color, false);
    }

    private void ctext(int cx, int y, String s, int color) {
        text(cx - tw(s) / 2, y, s, color);
    }

    private void button(int x0, int y0, int x1, int y1, String label, boolean sel, boolean center, boolean play) {
        box(x0, y0, x1, y1, sel ? P.hi() : P.d1(), sel ? P.mid() : P.bg());

        if (sel) {
            line(x0 + 1, y0 + 1, x1 - 1, y0 + 1, P.hi());
        }

        var tx = x0 + 5;

        if (play) {
            var cy = (y0 + y1) / 2;

            for (var i = 0; i < 4; i++) {
                line(x0 + 5 + i, cy - 3 + i, x0 + 5 + i, cy + 3 - i, P.hi());
            }

            tx = x0 + 14;
        }

        var color = sel ? P.bg() : P.hi();

        if (center) {
            ctext((x0 + x1) / 2 + 1, (y0 + y1) / 2 - 3, label, color);
        } else {
            text(tx, (y0 + y1) / 2 - 3, label, color);
        }
    }

    /** The mockup's restart mark: a small open circle, 7x7. */
    private void restartIcon(int x, int y, int color) {
        int[][] points = {
            { 2, 0 },
            { 3, 0 },
            { 4, 0 },
            { 5, 1 },
            { 6, 2 },
            { 6, 3 },
            { 6, 4 },
            { 5, 5 },
            { 4, 6 },
            { 3, 6 },
            { 2, 6 },
            { 1, 5 },
            { 0, 4 },
            { 0, 3 },
            { 0, 1 },
            { 1, 1 },
            { 1, 2 },
            { 0, 2 }
        };

        for (var point : points) {
            fill(x + point[0], y + point[1], x + point[0], y + point[1], color);
        }
    }

    private void triangleUp(int cx, int base, int color) {
        fill(cx, base - 3, cx, base - 3, color);
        line(cx - 1, base - 2, cx + 1, base - 2, color);
        line(cx - 1, base - 1, cx + 1, base - 1, color);
        line(cx - 2, base, cx + 2, base, color);
    }

    private void triangleDown(int cx, int top, int color) {
        line(cx - 2, top, cx + 2, top, color);
        line(cx - 1, top + 1, cx + 1, top + 1, color);
        line(cx - 1, top + 2, cx + 1, top + 2, color);
        fill(cx, top + 3, cx, top + 3, color);
    }

    /** Word wrap to {@code width}; a word longer than the line is broken by letters. */
    private List<String> wrap(String s, int width) {
        var out = new ArrayList<String>();
        var current = "";

        for (var word : s.split(" ")) {
            if (word.isEmpty()) {
                continue;
            }

            while (tw(word) > width) {
                var cut = word.length() - 1;

                while (cut > 1 && tw(word.substring(0, cut)) > width) {
                    cut--;
                }

                if (!current.isEmpty()) {
                    out.add(current);
                    current = "";
                }

                out.add(word.substring(0, cut));
                word = word.substring(cut);
            }

            var joined = current.isEmpty() ? word : current + " " + word;

            if (tw(joined) <= width) {
                current = joined;
            } else {
                out.add(current);
                current = word;
            }
        }

        if (!current.isEmpty()) {
            out.add(current);
        }

        return out;
    }

    /** Last resort for names made at run time: drop letters from the end and add "..". */
    private String fit(String s, int width) {
        if (tw(s) <= width) {
            return s;
        }

        var cut = s.length();

        while (cut > 1 && tw(s.substring(0, cut).trim() + "..") > width) {
            cut--;
        }

        return s.substring(0, cut).trim() + "..";
    }

    private static String display(Setting setting, @Nullable String value) {
        if (value == null) {
            return "-";
        }

        return switch (setting.kind()) {
            case BOOL -> {
                try {
                    yield Setting.parseBool(value) ? "ON" : "OFF";
                } catch (RuntimeException exception) {
                    yield value;
                }
            }
            case DECIMAL -> {
                try {
                    yield Setting.formatDecimal(Setting.parseNumber(value));
                } catch (RuntimeException exception) {
                    yield value;
                }
            }
            default -> value;
        };
    }

    // ------------------------------------------------------------------------------------------------ render

    @Override
    public void render(@NotNull GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g, mouseX, mouseY, partialTick);
        graphics = g;
        buildRows();
        var pose = g.pose();
        pose.pushPose();
        pose.translate(originX, originY, 0.0F);
        pose.scale(scale, scale, 1.0F);

        fill(0, 0, W - 1, H - 1, P.bg());
        drawTop();
        drawLeft();
        drawMiddle();
        drawPanel();
        box(0, 0, W - 1, H - 1, P.d1(), null);

        pose.popPose();
        graphics = null;
    }

    private void drawTop() {
        // The title is drawn at twice the font size.
        box(4, 4, 4 + tw("SETTINGS") * 2 + 12, 24, P.mid(), null);
        var pose = graphics.pose();
        pose.pushPose();
        pose.translate(10.0F, 7.0F, 0.0F);
        pose.scale(2.0F, 2.0F, 1.0F);
        graphics.drawString(font, "SETTINGS", 0, 0, P.hi(), false);
        pose.popPose();

        box(134, 7, 146, 21, P.hi(), null);
        ctext(141, 10, "Q", P.hi());
        box(460, 7, 472, 21, P.hi(), null);
        ctext(467, 10, "E", P.hi());
        var x0 = 150;
        var each = (456 - x0) / TABS.length;

        for (var i = 0; i < TABS.length; i++) {
            button(x0 + i * each, 7, x0 + (i + 1) * each, 21, TABS[i], i == tab, true, false);
        }

        line(2, 28, W - 3, 28, P.mid());
        line(132, 28, 132, H - 3, P.mid());
        line(343, 28, 343, H - 3, P.mid());
    }

    private void drawLeft() {
        var list = sections();
        sectionTop = Math.max(0, Math.min(sectionTop, Math.max(0, list.size() - LIST_ROWS)));

        for (var row = 0; row < LIST_ROWS && sectionTop + row < list.size(); row++) {
            var i = sectionTop + row;
            button(4, 33 + row * 15, 120, 33 + row * 15 + 12, list.get(i).label(), tab != 2 && i == section, false, false);
        }

        box(123, 33, 129, 120, P.d1(), null);
        var thumbTop = 42;
        var thumbBottom = 111;

        if (list.size() > LIST_ROWS) {
            var track = 111 - 42;
            var length = Math.max(8, track * LIST_ROWS / list.size());
            thumbTop = 42 + (track - length) * sectionTop / (list.size() - LIST_ROWS);
            thumbBottom = thumbTop + length;
        }

        fill(125, thumbTop, 127, thumbBottom, P.mid());
        triangleUp(126, 39, P.hi());
        triangleDown(126, 114, P.hi());

        // The red reset under the sections. A second click within 4 seconds does it.
        if (resetShown()) {
            var armed = System.currentTimeMillis() < resetArmedUntil;
            box(4, 124, 128, 137, RED, armed ? RED_DIM : P.bg());
            text(9, 127, armed ? "CLICK AGAIN TO RESET" : "RESET ALL TO DEFAULT", RED);
        }

        line(4, 141, 128, 141, P.mid());
        text(5, 146, "MODULES", P.mid());
        var modules = BLibSettings.modules();

        for (var i = 0; i < modules.size() && i < 4; i++) {
            button(4, 157 + i * 18, 128, 157 + i * 18 + 14, modules.get(i).label(), modules.get(i).id().equals(moduleId), false, false);
        }
    }

    private boolean resetShown() {
        if (tab == 2 || rows.isEmpty()) {
            return false;
        }

        return tab == 1 || (haveServer && canEdit);
    }

    private void drawMiddle() {
        var s = currentSection();
        String title;
        String count;

        if (tab == 2) {
            var shown = query.length() > 0 ? query : "";
            var cursor = (System.currentTimeMillis() / 500L) % 2L == 0L ? "_" : " ";
            count = rows.size() + " FOUND";
            var room = 194 - tw(count) - 12;
            title = "FIND: " + shown + cursor;

            while (tw(title) > room && shown.length() > 1) {
                shown = shown.substring(1);
                title = "FIND: .." + shown + cursor;
            }
        } else if (page != null) {
            var where = page.sectionLabel() == null ? "" : page.sectionLabel() + " / ";
            var name = page.setting().title();
            count = rows.size() + (page.setting().kind() == Setting.Kind.MAP
                ? (rows.size() == 1 ? " ENTRY" : " ENTRIES")
                : (rows.size() == 1 ? " SETTING" : " SETTINGS"));
            title = tw(where + name) + tw(count) + 20 <= 194 ? where + name : fit(name, 194 - tw(count) - 20);
        } else {
            count = rows.size() + (rows.size() == 1 ? " SETTING" : " SETTINGS");
            var heading = s == null ? (tab == 1 ? "MY SETTINGS" : "SERVER") : s.title();
            title = fit(heading, 194 - tw(count) - 20);
        }

        box(138, 33, 338, 49, P.mid(), null);
        text(144, 38, title, P.hi());
        text(332 - tw(count), 38, count, P.mid());

        if (rows.isEmpty()) {
            var note = tab == 2
                ? (query.isBlank() ? "Type to find any setting." : "Nothing matches that.")
                : (tab == 1 ? "No settings of your own here." : "This module has no settings.");
            var y = 58;

            for (var l : wrap(note, 186)) {
                text(144, y, l, P.mid());
                y += 10;
            }
        }

        for (var r = 0; r < ROWS && rowTop + r < rows.size(); r++) {
            drawRow(rows.get(rowTop + r), 53 + r * 15, rowTop + r == selected);
        }

        box(334, 53, 340, H - 22, P.d1(), null);

        if (rows.size() > ROWS) {
            var track = (H - 26) - 57;
            var length = Math.max(8, track * ROWS / rows.size());
            var top = 57 + (track - length) * rowTop / (rows.size() - ROWS);
            fill(336, top, 338, top + length, P.mid());
        } else {
            fill(336, 58, 338, 90, P.mid());
        }

        drawFooter();
    }

    private void drawRow(Row row, int y, boolean sel) {
        var setting = row.setting();
        box(138, y, 331, y + 13, sel ? P.hi() : P.d1(), sel ? P.d2() : P.bg());
        var x1 = 329;
        var cy = y + 1;
        int x0;
        var typingHere = row.key().equals(typingKey) && row.entry() == null || (typingKey != null && row.entry() != null && typingKey
            .equals(row.key() + "#" + row.entry()));

        if (setting.kind() == Setting.Kind.GROUP || (setting.kind() == Setting.Kind.MAP && row.entry() == null)) {
            var n = setting.kind() == Setting.Kind.GROUP ? setting.children().size() : mapView(row.key(), row.client()).size();
            var label = "EDIT (" + n + ")";
            x0 = x1 - (tw(label) + 8);
            box(x0, cy, x1, cy + 11, P.mid(), P.bg());
            ctext((x0 + x1) / 2 + 1, cy + 2, label, P.hi());
        } else if (setting.kind() == Setting.Kind.BOOL) {
            var value = display(setting, valueOf(row));
            var on = "ON".equals(value);
            x0 = x1 - 26;
            box(x0, cy, x1, cy + 11, on ? P.hi() : P.d1(), on ? P.mid() : P.bg());
            ctext((x0 + x1) / 2 + 1, cy + 2, value, on ? P.bg() : P.mid());
        } else {
            var value = typingHere ? typing + ((System.currentTimeMillis() / 500L) % 2L == 0L ? "_" : " ") : display(setting, valueOf(row));
            x0 = x1 - Math.max(tw(value) + 22, 40);
            box(x0, cy, x1, cy + 11, typingHere ? P.hi() : P.mid(), P.bg());

            if (!typingHere) {
                text(x0 + 2, cy + 2, "<", P.mid());
                text(x1 - 5, cy + 2, ">", P.mid());
            }

            ctext((x0 + x1) / 2 + 1, cy + 2, value, P.hi());
        }

        var rx = x0 - 4;

        if (setting.needsRestart() && row.entry() == null) {
            restartIcon(rx - 8, y + 3, !row.client() && PENDING.containsKey(row.key()) ? P.hi() : P.mid());
            rx -= 12;
        }

        if (changed(row)) {
            fill(140, y + 2, 141, y + 11, P.hi());
        }

        text(144, y + 3, fit(row.name(), rx - 2 - 144), P.hi());
    }

    private void drawFooter() {
        var now = System.currentTimeMillis();

        // The add-entry hint stays up only until the first letter: after that the box shows what is being typed.
        var typingNewEntry = typingKey != null && typingKey.equals("#new") && !typing.isEmpty();

        if (now < messageUntil && !message.isEmpty() && !typingNewEntry) {
            box(138, H - 19, 338, H - 6, RED, P.bg());
            text(144, H - 15, fit(message, 188), RED);
            return;
        }

        if (page != null && tab != 2) {
            var map = page.setting().kind() == Setting.Kind.MAP;

            if (map && editable(page)) {
                box(138, H - 19, 226, H - 6, P.mid(), P.bg());
                text(144, H - 15, typingKey != null && typingKey.equals("#new") ? fit(typing + "_", 76) : "+ ADD ENTRY", P.hi());
            }

            var back = "< BACK TO " + (page.sectionLabel() == null ? "" : page.sectionLabel());
            box(230, H - 19, 338, H - 6, P.mid(), P.bg());
            text(236, H - 15, tw(back) <= 100 ? back : "< BACK", P.hi());
            return;
        }

        if (tab == 0 && !haveServer) {
            box(138, H - 19, 338, H - 6, P.mid(), P.bg());
            ctext(239, H - 15, "JOIN A WORLD TO CHANGE THESE", P.hi());
            return;
        }

        if (tab == 0 && !canEdit) {
            box(138, H - 19, 338, H - 6, P.mid(), P.bg());
            ctext(239, H - 15, "VIEW ONLY - ONLY OPS CAN CHANGE", P.hi());
            return;
        }

        if (tab != 1 && !PENDING.isEmpty()) {
            var n = PENDING.size();
            var text = n == 1 ? "1 CHANGE WAITS FOR A RESTART" : n + " CHANGES WAIT FOR A RESTART";
            box(138, H - 19, 338, H - 6, P.mid(), P.bg());
            restartIcon(142, H - 16, P.hi());
            text(153, H - 15, text, P.hi());
        }
    }

    // ------------------------------------------------------------------------------------------------ the panel

    private record Line(
        String text,
        int color,
        int indent,
        boolean rule,
        boolean bullet
    ) {}

    private List<String> panelButtons(@Nullable Row row) {
        if (row == null || !editable(row)) {
            return List.of();
        }

        if (row.entry() != null) {
            var defaults = viewOf(row.setting().defaultValue());
            return defaults.containsKey(row.entry()) ? List.of("REMOVE ENTRY", "RESET TO DEFAULT") : List.of("REMOVE ENTRY");
        }

        if (row.setting().kind() == Setting.Kind.GROUP) {
            return List.of();
        }

        return List.of("RESET TO DEFAULT");
    }

    private void drawPanel() {
        var row = rows.isEmpty() ? null : rows.get(selected);
        var name = row == null
            ? (tab == 2 ? "SEARCH" : "SETTINGS")
            : (row.entry() != null ? entryName(row.entry()).toUpperCase(Locale.ROOT) : row.setting().title());

        // A heading too long for one line takes two, in a taller box; it is never shrunk or cut.
        var heading = wrap(name, RX1 - RX0 - 17);

        if (heading.size() > 2) {
            heading = List.of(heading.get(0), fit(String.join(" ", heading.subList(1, heading.size())), RX1 - RX0 - 17));
        }

        var headBottom = heading.size() > 1 ? 58 : 49;
        box(RX0, 33, RX1, headBottom, P.mid(), null);

        for (var k = 35; k < headBottom - 1; k += 2) {
            line(RX0 + 2, k, RX0 + 9, k, P.hi());
        }

        for (var i = 0; i < heading.size(); i++) {
            text(RX0 + 13, 38 + i * 9, heading.get(i), P.hi());
        }

        var lines = panelText(row);
        var buttons = panelButtons(row);
        var by = H - 6 - buttons.size() * 16;
        var top = headBottom + 5;
        var limit = buttons.isEmpty() ? H - 6 : by - 5;
        panelFit = Math.max(1, (limit - top) / 9);
        panelLines = lines.size();
        panelScroll = Math.max(0, Math.min(panelScroll, Math.max(0, lines.size() - panelFit)));
        var y = top;

        for (var i = panelScroll; i < lines.size() && y + 8 <= limit; i++) {
            var l = lines.get(i);

            if (l.rule()) {
                line(RX0, y + 3, RX1, y + 3, P.d1());
            } else {
                if (l.bullet()) {
                    fill(RX0 + 4, y + 2, RX0 + 6, y + 4, P.mid());
                }

                text(RX0 + 1 + l.indent(), y, l.text(), l.color());
            }

            y += 9;
        }

        // The description scrolls: arrows show there is more above or below.
        if (panelScroll > 0) {
            triangleUp(RX1 - 4, top + 3, P.hi());
        }

        if (panelScroll + panelFit < lines.size()) {
            triangleDown(RX1 - 4, limit - 4, P.hi());
        }

        if (!buttons.isEmpty()) {
            box(RX0, by - 3, RX1, H - 4, P.mid(), null);

            for (var i = 0; i < buttons.size(); i++) {
                button(RX0 + 3, by + i * 16, RX1 - 3, by + i * 16 + 13, buttons.get(i), false, false, true);
            }
        }
    }

    private List<Line> panelText(@Nullable Row row) {
        var out = new ArrayList<Line>();
        var width = RX1 - RX0 - 2;

        if (row == null) {
            var note = tab == 2
                ? "Type a word to find every setting that has it, in every module."
                : "Pick a setting to read what it does.";

            for (var l : wrap(note, width)) {
                out.add(new Line(l, P.hi(), 0, false, false));
            }

            return out;
        }

        var setting = row.setting();
        var description = row.entry() != null ? setting.entryDescription() : setting.description();

        if (!description.isEmpty()) {
            for (var l : wrap(description, width)) {
                out.add(new Line(l, P.hi(), 0, false, false));
            }

            out.add(new Line("", 0, 0, true, false));
        }

        if (row.foundIn() != null) {
            section(out, "FOUND IN:", List.of(row.foundIn()));
        }

        if (row.entry() != null) {
            section(out, setting.entryLabel(), List.of(row.entry()));
            var defaults = viewOf(setting.defaultValue());
            var d = defaults.get(row.entry());
            section(out, "DEFAULT:", List.of(d == null ? "Not on the built-in list" : Integer.toString(d)));
            section(out, "TAKES EFFECT:", List.of(setting.effectText()));
            return out;
        }

        if (setting.kind() != Setting.Kind.GROUP) {
            section(out, "TAKES EFFECT:", List.of(setting.effectText()));

            if (setting.needsRestart() && !row.client() && PENDING.containsKey(row.key())) {
                section(out, "WAITING:", List.of("Your change is saved and starts at the next restart."));
            }

            var defaults = new ArrayList<String>();

            if (setting.kind() == Setting.Kind.MAP) {
                defaults.add(viewOf(setting.defaultValue()).size() + " entries");
            } else {
                defaults.add(display(setting, setting.defaultValue()));
            }

            if (
                (setting.kind() == Setting.Kind.INT || setting.kind() == Setting.Kind.DECIMAL) && setting.min() > -1.0E300 && setting
                    .max() < 1.0E300
            ) {
                defaults.add("Range " + Setting.formatDecimal(setting.min()) + " to " + Setting.formatDecimal(setting.max()));
            }

            section(out, "DEFAULT:", defaults);
        }

        for (var info : setting.infoLines()) {
            section(out, info[0], List.of(info[1]));
        }

        return out;
    }

    private void section(List<Line> out, String label, List<String> items) {
        out.add(new Line(label, P.mid(), 0, false, false));

        for (var item : items) {
            var first = true;

            for (var l : wrap(item, RX1 - RX0 - 12)) {
                out.add(new Line(l, P.hi(), 9, false, first));
                first = false;
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ input

    private double hx(double mouseX) {
        return (mouseX - originX) / scale;
    }

    private double hy(double mouseY) {
        return (mouseY - originY) / scale;
    }

    private static boolean in(double x, double y, int x0, int y0, int x1, int y1) {
        return x >= x0 && x <= x1 && y >= y0 && y <= y1;
    }

    private void click() {
        if (minecraft != null) {
            minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
        }
    }

    private void switchTab(int to) {
        tab = Math.floorMod(to, TABS.length);
        page = null;
        section = 0;
        sectionTop = 0;
        rowTop = 0;
        selected = 0;
        panelScroll = 0;
        typingKey = null;
        readClientValues();
        click();
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int mouseButton) {
        if (mouseButton != 0) {
            return super.mouseClicked(mouseX, mouseY, mouseButton);
        }

        buildRows();
        var x = hx(mouseX);
        var y = hy(mouseY);

        // Typing ends with any click; a click on the same box carries on below.
        if (typingKey != null && !typingKey.equals("#new")) {
            commitTyping();
        }

        if (in(x, y, 134, 7, 146, 21)) {
            switchTab(tab - 1);
            return true;
        }

        if (in(x, y, 460, 7, 472, 21)) {
            switchTab(tab + 1);
            return true;
        }

        var each = (456 - 150) / TABS.length;

        for (var i = 0; i < TABS.length; i++) {
            if (in(x, y, 150 + i * each, 7, 150 + (i + 1) * each, 21)) {
                if (i != tab) {
                    switchTab(i);
                }

                return true;
            }
        }

        // Sections.
        var list = sections();

        for (var row = 0; row < LIST_ROWS && sectionTop + row < list.size(); row++) {
            if (in(x, y, 4, 33 + row * 15, 120, 33 + row * 15 + 12)) {
                if (tab == 2) {
                    tab = 0;
                    list = sections();
                }

                section = Math.min(sectionTop + row, list.size() - 1);
                page = null;
                rowTop = 0;
                selected = 0;
                panelScroll = 0;
                click();
                return true;
            }
        }

        if (in(x, y, 123, 33, 129, 45)) {
            sectionTop = Math.max(0, sectionTop - 1);
            return true;
        }

        if (in(x, y, 123, 108, 129, 120)) {
            sectionTop++;
            return true;
        }

        if (resetShown() && in(x, y, 4, 124, 128, 137)) {
            var now = System.currentTimeMillis();

            if (now < resetArmedUntil) {
                resetArmedUntil = 0L;
                resetAll();
            } else {
                resetArmedUntil = now + 4000L;
            }

            click();
            return true;
        }

        var modules = BLibSettings.modules();

        for (var i = 0; i < modules.size() && i < 4; i++) {
            if (in(x, y, 4, 157 + i * 18, 128, 157 + i * 18 + 14)) {
                moduleId = modules.get(i).id();
                lastModule = moduleId;

                if (tab == 2) {
                    tab = 0;
                }

                section = 0;
                sectionTop = 0;
                page = null;
                rowTop = 0;
                selected = 0;
                panelScroll = 0;
                click();
                return true;
            }
        }

        // Footer buttons on a list or group page.
        if (page != null && tab != 2) {
            if (in(x, y, 230, H - 19, 338, H - 6)) {
                back();
                return true;
            }

            if (page.setting().kind() == Setting.Kind.MAP && editable(page) && in(x, y, 138, H - 19, 226, H - 6)) {
                typingKey = "#new";
                typing = "";
                say(page.setting().entryHint() + ", then press Enter.");
                click();
                return true;
            }
        }

        // Rows.
        for (var r = 0; r < ROWS && rowTop + r < rows.size(); r++) {
            var ry = 53 + r * 15;

            if (!in(x, y, 138, ry, 331, ry + 13)) {
                continue;
            }

            var index = rowTop + r;

            if (index != selected) {
                panelScroll = 0;
            }

            selected = index;
            rowClick(rows.get(index), x, ry);
            return true;
        }

        if (in(x, y, 334, 53, 340, H - 22) && rows.size() > ROWS) {
            rowTop = (int) Math.round((y - 57) / (H - 26 - 57) * (rows.size() - ROWS));
            return true;
        }

        // Panel buttons.
        var row = rows.isEmpty() ? null : rows.get(selected);
        var buttons = panelButtons(row);
        var by = H - 6 - buttons.size() * 16;

        for (var i = 0; i < buttons.size(); i++) {
            if (in(x, y, RX0 + 3, by + i * 16, RX1 - 3, by + i * 16 + 13) && row != null) {
                panelButton(row, buttons.get(i));
                click();
                return true;
            }
        }

        return super.mouseClicked(mouseX, mouseY, mouseButton);
    }

    private void rowClick(Row row, double x, int y) {
        var setting = row.setting();
        var x1 = 329;

        if (setting.kind() == Setting.Kind.GROUP || (setting.kind() == Setting.Kind.MAP && row.entry() == null)) {
            var n = setting.kind() == Setting.Kind.GROUP ? setting.children().size() : mapView(row.key(), row.client()).size();
            var x0 = x1 - (tw("EDIT (" + n + ")") + 8);

            if (x >= x0) {
                open(row);
            }

            click();
            return;
        }

        if (!editable(row)) {
            click();
            return;
        }

        if (setting.kind() == Setting.Kind.BOOL) {
            if (x >= x1 - 26) {
                var value = valueOf(row);
                var on = value != null && "ON".equals(display(setting, value));
                change(row, Boolean.toString(!on));
            }

            click();
            return;
        }

        var shown = display(setting, valueOf(row));
        var x0 = x1 - Math.max(tw(shown) + 22, 40);

        if (x < x0) {
            click();
            return;
        }

        if (x <= x0 + 8 || x >= x1 - 8) {
            var current = valueOf(row);
            var number = current == null ? 0.0 : Setting.parseNumber(current);
            var step = row.entry() != null ? 5.0 : setting.stepSize();

            if (hasShiftDown()) {
                step *= 10.0;
            }

            number += x <= x0 + 8 ? -step : step;
            number = Math.max(row.entry() != null ? 0.0 : setting.min(), Math.min(setting.max(), number));
            number = Math.round(number / step) * step;
            change(row, setting.kind() == Setting.Kind.DECIMAL ? Setting.formatDecimal(number) : Long.toString(Math.round(number)));
        } else {
            typingKey = row.entry() != null ? row.key() + "#" + row.entry() : row.key();
            typing = "";
        }

        click();
    }

    private void open(Row row) {
        if (tab == 2) {
            // A search result opens on its own page, on its own tab, with its module and section selected.
            tab = row.client() ? 1 : 0;
            var colon = row.key().indexOf(':');
            moduleId = colon < 0 ? moduleId : row.key().substring(0, colon);
            lastModule = moduleId;
            var list = sections();
            section = 0;

            for (var i = 0; i < list.size(); i++) {
                if (list.get(i).label().equals(row.sectionLabel())) {
                    section = i;
                    sectionTop = Math.max(0, Math.min(i, list.size() - LIST_ROWS));
                }
            }

            readClientValues();
        }

        page = row;
        rowTop = 0;
        selected = 0;
        panelScroll = 0;
        typingKey = null;
    }

    private void back() {
        if (page == null) {
            return;
        }

        var from = page;
        page = null;
        typingKey = null;
        buildRows();

        for (var i = 0; i < rows.size(); i++) {
            if (rows.get(i).key().equals(from.key())) {
                selected = i;
                rowTop = Math.max(0, Math.min(i - ROWS / 2, rows.size() - ROWS));
                break;
            }
        }

        panelScroll = 0;
        click();
    }

    private void panelButton(Row row, String button) {
        if (row.entry() != null) {
            var map = mapOf(row.key(), row.client());

            if (button.equals("REMOVE ENTRY")) {
                map.remove(row.entry());
            } else {
                var d = parseMap(row.setting().defaultValue()).get(row.entry());

                if (d != null) {
                    map.put(row.entry(), d);
                }
            }

            setMap(row, map);
            return;
        }

        change(row, row.setting().defaultValue());
    }

    /** Resets everything on the page in view to default: the section, or one mob's or one list's page. */
    private void resetAll() {
        var count = 0;

        for (var row : rows) {
            var setting = row.setting();

            if (row.entry() != null) {
                // A list page resets the whole list once.
                if (count == 0) {
                    setMap(row, parseMap(setting.defaultValue()));
                    count++;
                }

                continue;
            }

            if (setting.kind() == Setting.Kind.GROUP) {
                for (var child : setting.children()) {
                    var childRow = new Row(BLibSettings.childKey(row.key(), child), child, row.client(), child.name(), null, null, null);
                    var value = rawValue(childRow.key(), childRow.client());

                    if (value != null && !same(child, value, child.defaultValue())) {
                        change(childRow, child.defaultValue());
                        count++;
                    }
                }

                continue;
            }

            var value = rawValue(row.key(), row.client());

            if (value != null && !same(setting, value, setting.defaultValue())) {
                change(row, setting.defaultValue());
                count++;
            }
        }

        say(count == 0 ? "Everything here is already at its default." : "Reset " + count + (count == 1 ? " setting." : " settings."));
    }

    private void commitTyping() {
        var key = typingKey;
        typingKey = null;

        if (key == null || typing.isBlank()) {
            return;
        }

        if (key.equals("#new")) {
            if (page == null || page.setting().kind() != Setting.Kind.MAP) {
                return;
            }

            var id = typing.trim().toLowerCase(Locale.ROOT);
            var map = mapOf(page.key(), page.client());

            if (map.containsKey(id)) {
                say("That one is already on the list.");
                return;
            }

            var d = parseMap(page.setting().defaultValue()).get(id);
            map.put(id, d == null ? 0 : d);
            setMap(page, map);
            say("Added. Set its number with < and >.");
            return;
        }

        for (var row : rows) {
            var rowKey = row.entry() != null ? row.key() + "#" + row.entry() : row.key();

            if (rowKey.equals(key)) {
                try {
                    var number = Setting.parseNumber(typing);
                    change(
                        row,
                        row.setting().kind() == Setting.Kind.DECIMAL ? Setting.formatDecimal(number) : Long.toString(Math.round(number))
                    );
                } catch (IllegalArgumentException exception) {
                    say("'" + typing + "' is not a number.");
                }

                return;
            }
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        var x = hx(mouseX);
        var y = hy(mouseY);
        var step = scrollY > 0 ? -1 : 1;

        if (in(x, y, 0, 29, 131, 122)) {
            sectionTop = Math.max(0, sectionTop + step);
            return true;
        }

        if (in(x, y, 133, 51, 342, H - 21)) {
            rowTop = Math.max(0, Math.min(rowTop + step, Math.max(0, rows.size() - ROWS)));
            return true;
        }

        if (in(x, y, 344, 29, W - 1, H - 1)) {
            panelScroll = Math.max(0, Math.min(panelScroll + step, Math.max(0, panelLines - panelFit)));
            return true;
        }

        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (typingKey != null) {
            if (keyCode == KEY_ENTER || keyCode == KEY_KP_ENTER) {
                commitTyping();
                return true;
            }

            if (keyCode == KEY_ESCAPE) {
                typingKey = null;
                return true;
            }

            if (keyCode == KEY_BACKSPACE) {
                typing = typing.isEmpty() ? "" : typing.substring(0, typing.length() - 1);
                return true;
            }

            return true;
        }

        if (tab == 2) {
            if (keyCode == KEY_BACKSPACE) {
                query = query.isEmpty() ? "" : query.substring(0, query.length() - 1);
                rowTop = 0;
                selected = 0;
                return true;
            }

            if (keyCode == KEY_ESCAPE && !query.isEmpty()) {
                query = "";
                return true;
            }
        } else {
            if (keyCode == KEY_Q) {
                switchTab(tab - 1);
                return true;
            }

            if (keyCode == KEY_E) {
                switchTab(tab + 1);
                return true;
            }

            if (keyCode == KEY_ESCAPE && page != null) {
                back();
                return true;
            }
        }

        if (keyCode == KEY_UP || keyCode == KEY_DOWN) {
            if (!rows.isEmpty()) {
                selected = Math.max(0, Math.min(rows.size() - 1, selected + (keyCode == KEY_UP ? -1 : 1)));
                panelScroll = 0;

                if (selected < rowTop) {
                    rowTop = selected;
                } else if (selected >= rowTop + ROWS) {
                    rowTop = selected - ROWS + 1;
                }
            }

            return true;
        }

        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (typingKey != null) {
            var isNew = typingKey.equals("#new");

            if (
                isNew
                    ? (codePoint >= 32 && codePoint != 127 && typing.length() < 120)
                    : ("0123456789.-".indexOf(codePoint) >= 0 && typing.length() < 12)
            ) {
                typing += codePoint;
            }

            return true;
        }

        if (tab == 2 && codePoint >= 32 && codePoint != 127 && query.length() < 40) {
            query += codePoint;
            rowTop = 0;
            selected = 0;
            panelScroll = 0;
            return true;
        }

        return super.charTyped(codePoint, modifiers);
    }

}
