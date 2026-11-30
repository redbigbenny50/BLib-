package com.blib.api.common.settings.v1;

import net.minecraft.server.MinecraftServer;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Nov 30 - one row on the settings screen ({@code /avp <module> settings}).
 * <p>
 * [stated] "the ability to get a long description of what the option does and what to expect as well as activating
 * gamerules or config settings while the game is running and any options that need a restart to allow the change then
 * apply it at restart."
 * </p>
 * <p>
 * Every value travels as text: {@code true}/{@code false} for a switch, a number for a number, and a JSON object
 * ({@code {"id": 5}}) for a list. The getter and setter take the server for server settings and {@code null} for a
 * player's own (MY SETTINGS) ones. A setter throws {@link IllegalArgumentException} for a value it will not take; the
 * message is shown to the player.
 * </p>
 */
public final class Setting {

    public enum Kind {
        /** ON / OFF. */
        BOOL,
        /** A whole number with {@code < >} arrows. */
        INT,
        /** A decimal number with {@code < >} arrows. */
        DECIMAL,
        /** A list of id = number entries, edited on its own page (add, change, remove). */
        MAP,
        /** A row that opens its own page of settings (one mob's stats, one hunter tier). */
        GROUP
    }

    public static final String RIGHT_AWAY = "Right away";

    public static final String AFTER_RESTART = "After a restart";

    final String id;

    final Kind kind;

    String name;

    @Nullable
    String title;

    String description = "";

    String effect = RIGHT_AWAY;

    boolean restart;

    final List<String[]> info = new ArrayList<>();

    double min = -Double.MAX_VALUE;

    double max = Double.MAX_VALUE;

    double step = 1.0;

    @Nullable
    Function<@Nullable MinecraftServer, String> getter;

    @Nullable
    BiConsumer<@Nullable MinecraftServer, String> setter;

    Supplier<String> defaultValue = () -> "";

    final List<Setting> children = new ArrayList<>();

    /** MAP only: the info label for an entry's id, e.g. "ADVANCEMENT:". */
    String entryLabel = "ID:";

    /** MAP only: what one entry's number means, shown on the entry's panel. */
    String entryDescription = "";

    /** MAP only: what to type when adding an entry. */
    String entryHint = "Type the id";

    private Setting(String id, Kind kind, String name) {
        this.id = id;
        this.kind = kind;
        this.name = name;
    }

    // ------------------------------------------------------------------------------------------------ factories

    public static Setting bool(
        String id,
        String name,
        Function<@Nullable MinecraftServer, Boolean> getter,
        BiConsumer<@Nullable MinecraftServer, Boolean> setter,
        boolean defaultValue
    ) {
        var setting = new Setting(id, Kind.BOOL, name);
        setting.getter = server -> Boolean.toString(getter.apply(server));
        setting.setter = (server, value) -> setter.accept(server, parseBool(value));
        setting.defaultValue = () -> Boolean.toString(defaultValue);
        return setting;
    }

    public static Setting integer(
        String id,
        String name,
        Function<@Nullable MinecraftServer, Integer> getter,
        BiConsumer<@Nullable MinecraftServer, Integer> setter,
        int defaultValue
    ) {
        var setting = new Setting(id, Kind.INT, name);
        setting.getter = server -> Integer.toString(getter.apply(server));
        setting.setter = (server, value) -> setter.accept(server, (int) Math.round(setting.clamp(parseNumber(value))));
        setting.defaultValue = () -> Integer.toString(defaultValue);
        return setting;
    }

    public static Setting decimal(
        String id,
        String name,
        Function<@Nullable MinecraftServer, Double> getter,
        BiConsumer<@Nullable MinecraftServer, Double> setter,
        double defaultValue
    ) {
        var setting = new Setting(id, Kind.DECIMAL, name);
        setting.step = 0.1;
        setting.getter = server -> formatDecimal(getter.apply(server));
        setting.setter = (server, value) -> setter.accept(server, setting.clamp(parseNumber(value)));
        setting.defaultValue = () -> formatDecimal(defaultValue);
        return setting;
    }

    /** A setting whose value is already text in the format above, read and written as is. */
    public static Setting raw(
        String id,
        Kind kind,
        String name,
        Function<@Nullable MinecraftServer, String> getter,
        BiConsumer<@Nullable MinecraftServer, String> setter,
        Supplier<String> defaultValue
    ) {
        var setting = new Setting(id, kind, name);
        setting.getter = getter;
        setting.setter = setter;
        setting.defaultValue = defaultValue;
        return setting;
    }

    /** A list of id = whole number entries. The value is a JSON object. */
    public static Setting map(
        String id,
        String name,
        Function<@Nullable MinecraftServer, String> getter,
        BiConsumer<@Nullable MinecraftServer, String> setter,
        Supplier<String> defaultValue
    ) {
        return raw(id, Kind.MAP, name, getter, setter, defaultValue);
    }

    public static Setting group(String id, String name, List<Setting> children) {
        var setting = new Setting(id, Kind.GROUP, name);
        setting.children.addAll(children);
        return setting;
    }

    // ------------------------------------------------------------------------------------------------ builders

    /** The long description shown in the right panel. */
    public Setting describe(String description) {
        this.description = description;
        return this;
    }

    /** The panel heading; the row name in capitals if not set. */
    public Setting title(String title) {
        this.title = title;
        return this;
    }

    /** When a change takes effect, e.g. "New spawns". Plain settings take effect right away. */
    public Setting effect(String effect) {
        this.effect = effect;
        return this;
    }

    /** The change is kept and applied the next time the server (or world) starts. */
    public Setting restart() {
        this.restart = true;
        this.effect = AFTER_RESTART;
        return this;
    }

    /** One more labelled line on the panel, e.g. "GAME RULE:" and the rule's id. */
    public Setting info(String label, String value) {
        info.add(new String[] { label, value });
        return this;
    }

    public Setting range(double min, double max) {
        this.min = min;
        this.max = max;
        return this;
    }

    public Setting step(double step) {
        this.step = step;
        return this;
    }

    public Setting entries(String entryLabel, String entryDescription, String entryHint) {
        this.entryLabel = entryLabel;
        this.entryDescription = entryDescription;
        this.entryHint = entryHint;
        return this;
    }

    // ------------------------------------------------------------------------------------------------ access

    public String id() {
        return id;
    }

    public Kind kind() {
        return kind;
    }

    public String name() {
        return name;
    }

    public String title() {
        return title != null ? title : name.toUpperCase(Locale.ROOT);
    }

    public String description() {
        return description;
    }

    public String effectText() {
        return effect;
    }

    public boolean needsRestart() {
        return restart;
    }

    public List<String[]> infoLines() {
        return info;
    }

    public double min() {
        return min;
    }

    public double max() {
        return max;
    }

    public double stepSize() {
        return step;
    }

    public List<Setting> children() {
        return children;
    }

    public String entryLabel() {
        return entryLabel;
    }

    public String entryDescription() {
        return entryDescription;
    }

    public String entryHint() {
        return entryHint;
    }

    public String defaultValue() {
        return defaultValue.get();
    }

    public boolean hasValue() {
        return kind != Kind.GROUP && getter != null;
    }

    public String get(@Nullable MinecraftServer server) {
        if (getter == null) {
            return "";
        }

        return getter.apply(server);
    }

    public void set(@Nullable MinecraftServer server, String value) {
        if (setter == null) {
            throw new IllegalArgumentException("This setting can't be changed here.");
        }

        setter.accept(server, value);
    }

    double clamp(double value) {
        return Math.max(min, Math.min(max, value));
    }

    // ------------------------------------------------------------------------------------------------ text

    public static boolean parseBool(String value) {
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "true", "on", "yes", "1" -> true;
            case "false", "off", "no", "0" -> false;
            default -> throw new IllegalArgumentException("'" + value + "' is not on or off.");
        };
    }

    public static double parseNumber(String value) {
        try {
            var number = Double.parseDouble(value.trim());

            if (Double.isNaN(number) || Double.isInfinite(number)) {
                throw new NumberFormatException();
            }

            return number;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("'" + value + "' is not a number.");
        }
    }

    /** Up to 4 decimals, no trailing zeros: 0.25, 40, 0.0125. */
    public static String formatDecimal(double value) {
        var rounded = Math.round(value * 10000.0) / 10000.0;

        if (rounded == Math.rint(rounded) && Math.abs(rounded) < 1.0E12) {
            return Long.toString((long) rounded);
        }

        var text = String.format(Locale.ROOT, "%.4f", rounded);

        while (text.endsWith("0")) {
            text = text.substring(0, text.length() - 1);
        }

        return text;
    }
}
