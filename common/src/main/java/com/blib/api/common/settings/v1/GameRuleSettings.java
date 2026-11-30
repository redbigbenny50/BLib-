package com.blib.api.common.settings.v1;

import net.minecraft.world.level.GameRules;

/**
 * Nov 30 - an ON / OFF game rule as a settings row. It reads and sets the world's own rule, exactly as
 * {@code /gamerule} does, so the two always agree and every rule's own change listener still runs.
 */
public final class GameRuleSettings {

    private static GameRules defaults;

    private GameRuleSettings() {}

    public static Setting bool(GameRules.Key<GameRules.BooleanValue> key, String name, String description) {
        return Setting.bool(
            key.getId(),
            name,
            server -> server == null ? defaultOf(key) : server.getGameRules().getBoolean(key),
            (server, value) -> {
                if (server == null) {
                    throw new IllegalArgumentException("Game rules belong to a world.");
                }

                server.getGameRules().getRule(key).set(value, server);
            },
            defaultOf(key)
        ).describe(description).info("GAME RULE:", key.getId());
    }

    /** {@return a rule's starting value, read from a fresh set of rules} */
    private static synchronized boolean defaultOf(GameRules.Key<GameRules.BooleanValue> key) {
        if (defaults == null) {
            defaults = new GameRules();
        }

        return defaults.getBoolean(key);
    }
}
