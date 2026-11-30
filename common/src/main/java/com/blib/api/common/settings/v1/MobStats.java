package com.blib.api.common.settings.v1;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.attributes.DefaultAttributes;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import com.blib.api.BLibAPI;
import com.blib.mod.BLib;

/**
 * Nov 30 - MOB STATS: health, damage, armor, toughness and speed for each of a module's mobs, set on the settings
 * screen.
 * <p>
 * [stated] "build mob stats for the other modules too where applicable". Each module lists its mobs as groups (one
 * group can hold several entity types, e.g. a caste and its strain forms) and BLib does the rest: the rows, the file
 * ({@code config/<module>-mobstats.json}, holding only the values that differ from the mod's own), and the change on
 * the mobs themselves.
 * </p>
 * <p>
 * The change is an attribute MODIFIER, never the base value, so nothing a mod does with base values is touched and the
 * default (no modifier) is always exactly the mod's own number. A stat whose own value is above 0 is scaled (40 health
 * set to 60 is +50% of base); a stat that starts at 0 (armor on a facehugger) has the difference added. Changes reach
 * mobs already in the world at once, and mobs loaded later as they load. Current health keeps its share of the maximum,
 * so a half-health mob stays at half.
 * </p>
 */
public final class MobStats {

    /** The modifier every stat change is made with. */
    public static final ResourceLocation MODIFIER = ResourceLocation.fromNamespaceAndPath("blib", "settings_mob_stat");

    /** One mob on the MOB STATS page. {@code types} is read when first needed, after every mod has registered. */
    public record Group(
        String key,
        String name,
        Supplier<List<EntityType<?>>> types
    ) {}

    public record Stat(
        String id,
        String name,
        Holder<Attribute> attribute,
        double step,
        double min,
        double max,
        String text
    ) {}

    public static final List<Stat> STATS = List.of(
        new Stat(
            "health",
            "Health",
            Attributes.MAX_HEALTH,
            1.0,
            1.0,
            10000.0,
            "How much damage it takes to kill. A player has 20 (10 hearts)."
        ),
        new Stat(
            "damage",
            "Damage",
            Attributes.ATTACK_DAMAGE,
            0.5,
            0.0,
            1000.0,
            "Damage from its normal melee hit, before armor. Special attacks that set their own damage are not changed."
        ),
        new Stat(
            "armor",
            "Armor",
            Attributes.ARMOR,
            1.0,
            0.0,
            30.0,
            "Armor points. Minecraft caps armor at 30. A full diamond suit is 20."
        ),
        new Stat(
            "toughness",
            "Toughness",
            Attributes.ARMOR_TOUGHNESS,
            1.0,
            0.0,
            20.0,
            "How well its armor holds up against big hits. Minecraft caps toughness at 20. Diamond armor gives 8."
        ),
        new Stat(
            "speed",
            "Speed",
            Attributes.MOVEMENT_SPEED,
            0.01,
            0.01,
            2.0,
            "Walking speed. A player walks at 0.1; most mobs are between 0.2 and 0.35."
        )
    );

    private record Module(
        String id,
        Path file,
        Supplier<List<Group>> source
    ) {}

    private static final Map<String, Module> MODULES = new ConcurrentHashMap<>();

    private static final Map<String, List<Group>> GROUPS = new ConcurrentHashMap<>();

    /** module, then group key, then stat id, to value. Only values that differ from the mod's own. */
    private static final Map<String, Map<String, Map<String, Double>>> OVERRIDES = new ConcurrentHashMap<>();

    /** Entity type to its module and group, rebuilt when a module's groups are first read. */
    private static volatile Map<EntityType<?>, String[]> index;

    /**
     * Goes up on every change, so a mod with its own stat bonuses (avp_alien's strains) knows to work them out again.
     */
    private static volatile int generation;

    private MobStats() {}

    public static int generation() {
        return generation;
    }

    /**
     * Registers a module's mobs. {@code fileName} is the config file, e.g. {@code avp_alien-mobstats.json}.
     */
    public static void register(String moduleId, String fileName, Supplier<List<Group>> groups) {
        MODULES.put(moduleId, new Module(moduleId, BLibAPI.getGameDirectory().resolve("config").resolve(fileName), groups));
        GROUPS.remove(moduleId);
        OVERRIDES.remove(moduleId);
        index = null;
    }

    public static List<Group> groups(String moduleId) {
        var module = MODULES.get(moduleId);

        if (module == null) {
            return List.of();
        }

        return GROUPS.computeIfAbsent(moduleId, id -> List.copyOf(module.source().get()));
    }

    // ------------------------------------------------------------------------------------------------ the page

    /** {@return the MOB STATS section for a module: one row per mob, each opening its stats} */
    public static SettingsSection section(String moduleId, String intro) {
        var rows = new ArrayList<Setting>();

        for (var group : groups(moduleId)) {
            var types = group.types().get();

            if (types.isEmpty()) {
                continue;
            }

            var children = new ArrayList<Setting>();

            for (var stat : STATS) {
                var base = baseOf(types.get(0), stat.attribute());

                // A stat the mob does not have, or a speed or damage of 0 (an egg, a hugger that never bites), is left
                // out: there is nothing to scale and adding to it would change what the mob is.
                if (base == null || (base <= 0.0 && (stat == STATS.get(1) || stat == STATS.get(4)))) {
                    continue;
                }

                var defaultValue = base;
                children.add(
                    Setting.decimal(
                        stat.id(),
                        stat.name(),
                        server -> value(moduleId, group.key(), stat.id(), defaultValue),
                        (server, value) -> set(server, moduleId, group.key(), stat.id(), value, defaultValue),
                        defaultValue
                    )
                        .step(stat.step())
                        .range(stat.min(), stat.max())
                        .title(group.name().toUpperCase(java.util.Locale.ROOT) + " " + stat.name().toUpperCase(java.util.Locale.ROOT))
                        .describe(stat.text() + " " + intro)
                );
            }

            if (!children.isEmpty()) {
                rows.add(
                    Setting.group(group.key(), group.name(), children)
                        .describe("Health, damage, armor, toughness and speed for the " + group.name() + ". " + intro)
                );
            }
        }

        return new SettingsSection("MOB STATS", "MOB STATS", rows);
    }

    @Nullable
    private static Double baseOf(EntityType<?> type, Holder<Attribute> attribute) {
        try {
            @SuppressWarnings("unchecked")
            var supplier = DefaultAttributes.getSupplier((EntityType<? extends LivingEntity>) type);

            if (supplier == null || !supplier.hasAttribute(attribute)) {
                return null;
            }

            return supplier.getBaseValue(attribute);
        } catch (RuntimeException exception) {
            return null;
        }
    }

    // ------------------------------------------------------------------------------------------------ values

    private static Map<String, Map<String, Double>> overrides(String moduleId) {
        return OVERRIDES.computeIfAbsent(moduleId, id -> {
            var map = new LinkedHashMap<String, Map<String, Double>>();
            var module = MODULES.get(id);

            if (module == null || !Files.exists(module.file())) {
                return map;
            }

            try {
                var json = JsonParser.parseString(Files.readString(module.file(), StandardCharsets.UTF_8)).getAsJsonObject();

                for (var entry : json.entrySet()) {
                    if (!entry.getValue().isJsonObject()) {
                        continue;
                    }

                    var stats = new LinkedHashMap<String, Double>();

                    for (var stat : entry.getValue().getAsJsonObject().entrySet()) {
                        try {
                            stats.put(stat.getKey(), stat.getValue().getAsDouble());
                        } catch (RuntimeException ignored) {
                            BLib.LOGGER.warn(
                                "[BLib] {}: {}.{} is not a number; skipped",
                                module.file().getFileName(),
                                entry.getKey(),
                                stat.getKey()
                            );
                        }
                    }

                    map.put(entry.getKey(), stats);
                }
            } catch (Exception exception) {
                BLib.LOGGER.warn("[BLib] Could not read {}: {} - mob stats are at their defaults", module.file(), exception.toString());
            }

            return map;
        });
    }

    private static double value(String moduleId, String group, String stat, double defaultValue) {
        var stats = overrides(moduleId).get(group);
        var value = stats == null ? null : stats.get(stat);
        return value == null ? defaultValue : value;
    }

    private static synchronized void set(
        @Nullable MinecraftServer server,
        String moduleId,
        String group,
        String stat,
        double value,
        double defaultValue
    ) {
        var all = overrides(moduleId);
        var stats = all.computeIfAbsent(group, g -> new LinkedHashMap<>());

        if (Math.abs(value - defaultValue) < 1.0E-6) {
            stats.remove(stat);

            if (stats.isEmpty()) {
                all.remove(group);
            }
        } else {
            stats.put(stat, value);
        }

        save(moduleId);
        generation++;

        if (server != null) {
            refresh(server, moduleId, group);
        }
    }

    private static void save(String moduleId) {
        var module = MODULES.get(moduleId);

        if (module == null) {
            return;
        }

        var json = new JsonObject();
        json.addProperty(
            "_comment",
            "Mob stats set on the settings screen (/avp " + moduleId
                + " settings). Only values that differ from the mod's own are here; delete a line to go back to the default."
        );

        for (var entry : overrides(moduleId).entrySet()) {
            var stats = new JsonObject();
            entry.getValue().forEach(stats::addProperty);
            json.add(entry.getKey(), stats);
        }

        try {
            Files.createDirectories(module.file().getParent());
            Files.writeString(
                module.file(),
                new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(json),
                StandardCharsets.UTF_8
            );
        } catch (Exception exception) {
            throw new IllegalArgumentException("The mob stats file could not be written.");
        }
    }

    // ------------------------------------------------------------------------------------------------ the mobs

    private static Map<EntityType<?>, String[]> index() {
        var built = index;

        if (built == null) {
            built = new IdentityHashMap<>();

            for (var module : MODULES.keySet()) {
                for (var group : groups(module)) {
                    for (var type : group.types().get()) {
                        built.put(type, new String[] { module, group.key() });
                    }
                }
            }

            index = built;
        }

        return built;
    }

    /** BLib calls this for every entity that joins a server world. */
    public static void onEntityLoad(Entity entity) {
        if (MODULES.isEmpty() || entity.level().isClientSide() || !(entity instanceof LivingEntity living)) {
            return;
        }

        var found = index().get(entity.getType());

        if (found != null) {
            apply(living, found[0], found[1]);
        }
    }

    private static void refresh(MinecraftServer server, String moduleId, String group) {
        for (var level : server.getAllLevels()) {
            for (var entity : level.getAllEntities()) {
                if (!(entity instanceof LivingEntity living)) {
                    continue;
                }

                var found = index().get(entity.getType());

                if (found != null && found[0].equals(moduleId) && found[1].equals(group)) {
                    apply(living, moduleId, group);
                }
            }
        }
    }

    private static void apply(LivingEntity living, String moduleId, String group) {
        var stats = overrides(moduleId).get(group);
        var maxBefore = living.getMaxHealth();

        for (var stat : STATS) {
            var instance = living.getAttribute(stat.attribute());

            if (instance == null) {
                continue;
            }

            var base = baseOf(living.getType(), stat.attribute());
            var wanted = stats == null ? null : stats.get(stat.id());
            var existing = instance.getModifier(MODIFIER);

            if (wanted == null || base == null) {
                if (existing != null) {
                    instance.removeModifier(MODIFIER);
                }

                continue;
            }

            AttributeModifier modifier = base > 0.0
                ? new AttributeModifier(MODIFIER, wanted / base - 1.0, AttributeModifier.Operation.ADD_MULTIPLIED_BASE)
                : new AttributeModifier(MODIFIER, wanted - base, AttributeModifier.Operation.ADD_VALUE);

            if (
                existing != null && existing.operation() == modifier.operation() && Math.abs(existing.amount() - modifier.amount()) < 1.0E-9
            ) {
                continue;
            }

            instance.addOrReplacePermanentModifier(modifier);
        }

        var maxAfter = living.getMaxHealth();

        if (maxBefore > 0.0F && maxAfter != maxBefore) {
            living.setHealth(living.getHealth() * (maxAfter / maxBefore));
        }
    }

    /**
     * {@return an attribute's base value with this screen's change counted in} - for a mod that works out its own
     * bonuses from the base value (a strain's +20%), so the bonus follows the stat set here.
     */
    public static double effectiveBase(LivingEntity living, Holder<Attribute> attribute) {
        var instance = living.getAttribute(attribute);

        if (instance == null) {
            return 0.0;
        }

        var base = instance.getBaseValue();
        var modifier = instance.getModifier(MODIFIER);

        if (modifier == null) {
            return base;
        }

        return modifier.operation() == AttributeModifier.Operation.ADD_VALUE ? base + modifier.amount() : base * (1.0 + modifier.amount());
    }

    /** For tests and commands: forget what was read so the file is read again. */
    public static void reload() {
        OVERRIDES.clear();
        generation++;
    }
}
