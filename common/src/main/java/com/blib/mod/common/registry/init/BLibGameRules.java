package com.blib.mod.common.registry.init;

import net.minecraft.world.level.GameRules;

import com.blib.internal.mixin.MixinGameRulesAccessor;
import com.blib.internal.mixin.MixinGameRulesBooleanValueAccessor;

public final class BLibGameRules {

    public static final GameRules.Key<GameRules.BooleanValue> TERRITORY_BUILD_PROTECTION = MixinGameRulesAccessor
        .blib$register(
            "blibTerritoryBuildProtection",
            GameRules.Category.MISC,
            MixinGameRulesBooleanValueAccessor.blib$create(true)
        );

    /** Claim HUD switches, one game rule per feature. */
    public static final GameRules.Key<GameRules.BooleanValue> CLAIM_MAP_OVERLAY = MixinGameRulesAccessor
        .blib$register(
            "blibClaimMapOverlay",
            GameRules.Category.MISC,
            MixinGameRulesBooleanValueAccessor.blib$create(true)
        );

    public static final GameRules.Key<GameRules.BooleanValue> CLAIM_HUD_MESSAGES = MixinGameRulesAccessor
        .blib$register(
            "blibClaimHudMessages",
            GameRules.Category.MISC,
            MixinGameRulesBooleanValueAccessor.blib$create(true)
        );

    /**
     * The just-goap 0.4.1 sensing optimisations: a {@code null} sensor reading is remembered for the rest of the tick
     * instead of re-sensed on every read, and sensors wrapped in {@code Sensors.every} hold their value for their
     * refresh window. {@code false} restores the just-goap 0.4.0 behaviour from the next agent tick, with no restart.
     */
    public static final GameRules.Key<GameRules.BooleanValue> GOAP_SENSING_OPTIMIZATIONS = MixinGameRulesAccessor
        .blib$register(
            "blibGoapSensingOptimizations",
            GameRules.Category.MOBS,
            MixinGameRulesBooleanValueAccessor.blib$create(true)
        );

    /**
     * just-goap only calls an action's {@code onFinish} when its plan completes, goes INVALID or the action's own
     * effects are met; not on ABORT, when the plan is displaced (REPLACE_ACTIVE), or when the agent abandons all plans,
     * so cleanup in {@code onFinish} would be skipped on those paths. {@code true} makes BLib call it for every action
     * that had started and then vanished, and when an agent dies with plans running. {@code false} restores plain
     * just-goap behaviour from the next tick.
     */
    public static final GameRules.Key<GameRules.BooleanValue> GOAP_FINISH_GUARANTEE = MixinGameRulesAccessor
        .blib$register(
            "blibGoapFinishGuarantee",
            GameRules.Category.MOBS,
            MixinGameRulesBooleanValueAccessor.blib$create(true)
        );

    /**
     * An exception thrown inside a GOAP agent update (a sensor, the planner, an action) would escape into the entity
     * tick and crash the server. {@code true} catches it, logs it once per mob type and cause, abandons the agent's
     * plans and rests that agent for one second. {@code false} lets it propagate, for when a crash report is wanted.
     */
    public static final GameRules.Key<GameRules.BooleanValue> GOAP_ERROR_ISOLATION = MixinGameRulesAccessor
        .blib$register(
            "blibGoapErrorIsolation",
            GameRules.Category.MOBS,
            MixinGameRulesBooleanValueAccessor.blib$create(true)
        );

    /**
     * Fixes two EntitySenseCache bugs: {@code getByItem} not refreshing the scan (returning whatever another query last
     * loaded), and {@code getByClass} storing superclass results with the scan buckets (so a later wider query counted
     * an entity twice). {@code false} uses the old behaviour, from the next refresh of each cache.
     */
    public static final GameRules.Key<GameRules.BooleanValue> SENSE_CACHE_FIXES = MixinGameRulesAccessor
        .blib$register(
            "blibSenseCacheFixes",
            GameRules.Category.MOBS,
            MixinGameRulesBooleanValueAccessor.blib$create(true)
        );

    /**
     * A mob whose target is out of reach gets a partial path every search, and searches again as soon as it reaches the
     * end, which can eat a large share of the server tick. {@code true} rests a mob that keeps getting the same partial
     * path from the same spot (10 ticks, doubling to 5 seconds), clearing the moment the mob or its target moves two
     * blocks or a search reaches. {@code false} searches every time.
     */
    public static final GameRules.Key<GameRules.BooleanValue> PATH_PARTIAL_BACKOFF = MixinGameRulesAccessor
        .blib$register(
            "blibPathPartialBackoff",
            GameRules.Category.MOBS,
            MixinGameRulesBooleanValueAccessor.blib$create(true)
        );

    /**
     * Without this, {@code MoveToPosAction} reports FINISHED ("arrived") when vanilla navigation finds no path at all
     * (an idle navigator reads as done), and a mob at the end of a partial path re-paths in place forever as MOVING.
     * {@code true}: FINISHED means arrived, a missing path or a dead-end partial path reports NO_PATH, and a mob rests
     * a moment before searching the same failed destination again. {@code false} restores the old results.
     */
    public static final GameRules.Key<GameRules.BooleanValue> MOVE_TO_POS_RESULT_FIX = MixinGameRulesAccessor
        .blib$register(
            "blibMoveToPosResultFix",
            GameRules.Category.MOBS,
            MixinGameRulesBooleanValueAccessor.blib$create(true)
        );

    /**
     * Performance: a mob chasing a moving target would re-plan its whole route every time the target shifted a few
     * blocks, and block-breaking searches always run on the server thread. {@code true}: within 16 blocks nothing
     * changes; beyond 16 the re-plan waits 10 ticks (20 beyond 32) and the target must move 15% of the distance first.
     * {@code false} restores re-planning on every small move.
     */
    public static final GameRules.Key<GameRules.BooleanValue> PATH_CHASE_BUDGET = MixinGameRulesAccessor
        .blib$register(
            "blibPathChaseBudget",
            GameRules.Category.MOBS,
            MixinGameRulesBooleanValueAccessor.blib$create(true)
        );

    /**
     * Performance: a wander that finds no spot, or no path to it, gives up and is chosen again the next tick, searching
     * every tick. {@code true}: after a failed wander the mob stands for two seconds before trying again (anything more
     * urgent still interrupts). {@code false} restores retrying every tick.
     */
    public static final GameRules.Key<GameRules.BooleanValue> WANDER_FAILURE_PAUSE = MixinGameRulesAccessor
        .blib$register(
            "blibWanderFailurePause",
            GameRules.Category.MOBS,
            MixinGameRulesBooleanValueAccessor.blib$create(true)
        );

    /**
     * Performance: a mob's pathfinder keeps its block lookups from one search to the next instead of re-reading every
     * block each time, as long as nothing changed nearby (see BlockChangeLog). {@code false} clears them before every
     * search.
     */
    public static final GameRules.Key<GameRules.BooleanValue> PATH_CACHE_REUSE = MixinGameRulesAccessor
        .blib$register(
            "blibPathCacheReuse",
            GameRules.Category.MOBS,
            MixinGameRulesBooleanValueAccessor.blib$create(true)
        );

    /**
     * Performance: a search to a target the mob just failed to reach gets a smaller node budget each time it repeats
     * (half, a quarter, then an eighth), so a mob chasing something it cannot reach does not run every search to the
     * full node limit. {@code false} gives every search the full budget.
     */
    public static final GameRules.Key<GameRules.BooleanValue> PATH_FAILED_SEARCH_CAP = MixinGameRulesAccessor
        .blib$register(
            "blibPathFailedSearchCap",
            GameRules.Category.MOBS,
            MixinGameRulesBooleanValueAccessor.blib$create(true)
        );

    /**
     * Advanced blood: hits spray blood that lands and stains the world, runs, drips, pools, dries and washes away;
     * wounded mobs leave trails, weapons and footprints get bloody. Each mod's blood types (yautja glowing green,
     * xenomorph acid by strain) come from data packs; see BloodType. On by default; a world that already saved the rule
     * keeps its own value.
     */
    public static final GameRules.Key<GameRules.BooleanValue> ADVANCED_BLOOD = MixinGameRulesAccessor
        .blib$register(
            "advancedBlood",
            GameRules.Category.MISC,
            MixinGameRulesBooleanValueAccessor.blib$create(true)
        );

    private BLibGameRules() {}

    public static void initialize() {
        // Loads the static game rule registration.
    }
}
