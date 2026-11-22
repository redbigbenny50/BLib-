package com.blib.api.common.pathfinding.v1.movement;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.blib.mod.BLib;

/**
 * Nov 10 - CLIMB DEBUG LOGGING. [stated] testers report climbers that "geek and spazz", hang in place, or never climb,
 * and the log said nothing: no part of the climb was ever written down. With {@code /blib debug climbing on}, every
 * climbing mob within {@value #WATCH_RANGE} blocks of a player who switched it on writes one short line to the game log
 * for each thing it decides - climbing allowed or refused and why, each climbing search and what it chose, grabbing a
 * wall, letting go and why, stepping across a ledge, a mantle - tagged {@code [ClimbDebug]} so a log can be searched.
 * <p>
 * <b>Cost.</b> Off by default; while off, every hook is a single static boolean read. While on, each mob writes at most
 * {@value #MAX_LINES_PER_SECOND} lines a second, so a fight cannot flood the log. Nothing is saved: switching it off,
 * or a restart, forgets every watcher.
 * </p>
 */
public final class SurfaceClimbDebug {

    /** Mobs further than this from every watching player stay quiet. */
    public static final double WATCH_RANGE = 64.0;

    /** At most this many lines a second from any one mob. */
    public static final int MAX_LINES_PER_SECOND = 6;

    private static final int MAX_RATE_SLOTS = 512;

    private static final Set<UUID> WATCHERS = ConcurrentHashMap.newKeySet();

    /** Per mob (entity id): the second it last wrote in, and how many lines it wrote in that second. */
    private static final Map<Integer, long[]> RATE = new ConcurrentHashMap<>();

    private static volatile boolean enabled;

    /**
     * Switches climb logging on or off for a player.
     *
     * @param player the player's id
     * @param on     true to switch it on
     * @return how many players now watch
     */
    public static int setWatching(UUID player, boolean on) {
        if (on) {
            WATCHERS.add(player);
        } else {
            WATCHERS.remove(player);
        }

        enabled = !WATCHERS.isEmpty();

        if (!enabled) {
            RATE.clear();
        }

        return WATCHERS.size();
    }

    /** {@return whether anyone has climb logging on} A plain read; the hooks check this first. */
    public static boolean isEnabled() {
        return enabled;
    }

    /**
     * {@return whether this mob is near a player who has climb logging on} Main thread only (it reads the player list).
     *
     * @param mob the mob
     */
    public static boolean isWatched(Entity mob) {
        if (!enabled || !(mob.level() instanceof ServerLevel level)) {
            return false;
        }

        var rangeSqr = WATCH_RANGE * WATCH_RANGE;

        for (var player : level.players()) {
            if (WATCHERS.contains(player.getUUID()) && player.distanceToSqr(mob) <= rangeSqr) {
                return true;
            }
        }

        return false;
    }

    /**
     * Writes one line for a watched mob. Main thread.
     *
     * @param mob   the mob
     * @param event what happened, a few words
     */
    public static void log(Entity mob, String event) {
        if (!enabled || !isWatched(mob)) {
            return;
        }

        write(tag(mob), mob.getId(), event);
    }

    /**
     * {@return the tag a pathfinder search writes under, or null when the mob is not watched} Main thread; the result
     * is handed to the pathfinder, which may search on a worker thread.
     *
     * @param mob the mob
     */
    public static @Nullable String tagIfWatched(Entity mob) {
        return isWatched(mob) ? tag(mob) : null;
    }

    /**
     * Writes one line under a tag already taken on the main thread. Safe from any thread.
     *
     * @param tag      the mob's tag from {@link #tagIfWatched}
     * @param entityId the mob's entity id, for the rate limit
     * @param event    what happened
     */
    public static void write(@Nullable String tag, int entityId, String event) {
        if (!enabled || tag == null) {
            return;
        }

        // Bounded: one slot per mob that has logged; a long session near many mobs is simply reset.
        if (RATE.size() > MAX_RATE_SLOTS) {
            RATE.clear();
        }

        var second = System.currentTimeMillis() / 1000L;
        var slot = RATE.computeIfAbsent(entityId, id -> new long[] { second, 0L });

        synchronized (slot) {
            if (slot[0] != second) {
                slot[0] = second;
                slot[1] = 0L;
            }

            if (++slot[1] > MAX_LINES_PER_SECOND) {
                return;
            }
        }

        BLib.LOGGER.info("[ClimbDebug] {} {}", tag, event);
    }

    /**
     * {@return a short account of what is driving the mob right now} - its running GOAP actions and its route state,
     * for the "holding still" line: when a climber stops being moved, this says whether a route is still being worked
     * out, the route ended, or another action (an attack, a lunge, a roar) has taken over.
     *
     * @param mob the mob
     */
    public static String describeActivity(Entity mob) {
        var text = new StringBuilder();

        if (mob instanceof com.blib.api.common.goap.v1.GOAPUser<?> user) {
            var agent = user.blib$getGOAPAgentOrNull();
            var concurrent = agent == null
                ? null
                : com.blib.api.common.goap.v1.plan.FinishGuaranteePlanExecutor.unwrapConcurrent(
                    agent.getBackingAgent().getPlanExecutor()
                );
            text.append("actions=[");

            if (concurrent != null) {
                var first = true;

                for (var plan : concurrent.getActivePlans()) {
                    var index = plan.getCurrentActionIndex();
                    var actions = plan.getActions();

                    if (index >= 0 && index < actions.size()) {
                        text.append(first ? "" : ", ").append(actions.get(index).getName());
                        first = false;
                    }
                }
            }

            text.append("]");
        }

        if (mob instanceof com.blib.api.common.pathfinding.v1.navigator.PathNavigatorUser navigatorUser) {
            var state = navigatorUser.getPathNavigator().getState();
            var node = state.getCurrentNode();
            text.append(" route=")
                .append(
                    state.isPathPending() ? "being planned" : state.isNavigating() ? "following" : state.isDone() ? "finished" : "none"
                );

            if (node != null) {
                text.append(" at ")
                    .append(node.getX())
                    .append(',')
                    .append(node.getY())
                    .append(',')
                    .append(node.getZ())
                    .append(' ')
                    .append(node.getTerrainType());
            }
        }

        return text.toString();
    }

    /**
     * 🚨 Nov 10 - THE CLIMB REPORT: written WITHOUT {@code /blib debug climbing}, for the few events that mean a climb
     * truly failed - a stall it could not route round, a hop onto a top that kept failing, a mantle that timed out.
     * [tester] reports arrive from players who never turned the debug on ("they still struggle ... with slabs"), and
     * the log they send then says nothing. These lines say where, what it was trying to reach, and EVERY solid block
     * around the body (with its shape: slab half, stair facing), so one ordinary log pins down the geometry that beat
     * it.
     * <p>
     * Rare by nature, and capped anyway: one line per mob per {@value #REPORT_MOB_GAP_MS} ms and
     * {@value #REPORT_MAX_PER_MINUTE} a minute in all. Main thread.
     * </p>
     *
     * @param mob   the mob
     * @param event what failed, a few words
     */
    public static void report(Entity mob, String event) {
        var now = System.currentTimeMillis();

        synchronized (REPORTS) {
            if (now - reportMinuteStart > 60_000L) {
                reportMinuteStart = now;
                reportsThisMinute = 0;
            }

            if (reportsThisMinute >= REPORT_MAX_PER_MINUTE) {
                return;
            }

            var last = REPORTS.get(mob.getId());

            if (last != null && now - last < REPORT_MOB_GAP_MS) {
                return;
            }

            if (REPORTS.size() > MAX_RATE_SLOTS) {
                REPORTS.clear();
            }

            REPORTS.put(mob.getId(), now);
            reportsThisMinute++;
        }

        BLib.LOGGER.info(
            "[ClimbReport] {} {} | {} | blocks round it: {}",
            tag(mob),
            event,
            describeActivity(mob),
            describeSurroundings(mob)
        );
    }

    private static final Map<Integer, Long> REPORTS = new java.util.HashMap<>();

    private static long reportMinuteStart;

    private static int reportsThisMinute;

    /** The least time between two climb reports for one mob, in milliseconds. */
    private static final long REPORT_MOB_GAP_MS = 10_000L;

    /** The most climb reports written in a minute, all mobs together. */
    private static final int REPORT_MAX_PER_MINUTE = 20;

    /**
     * {@return every block with a collision shape in a 3 x 5 x 3 box round the mob's feet} (one below to three above),
     * as {@code dx,dy,dz=block[properties]} relative to the block the feet are in. Shape properties (slab type, stair
     * facing and half) are what usually matters, so they are included; air and plants are left out.
     */
    private static String describeSurroundings(Entity mob) {
        var level = mob.level();
        var feet = mob.blockPosition();
        var text = new StringBuilder();
        var cursor = new net.minecraft.core.BlockPos.MutableBlockPos();

        for (var dy = -1; dy <= 3; dy++) {
            for (var dx = -1; dx <= 1; dx++) {
                for (var dz = -1; dz <= 1; dz++) {
                    cursor.set(feet.getX() + dx, feet.getY() + dy, feet.getZ() + dz);
                    var state = level.getBlockState(cursor);

                    if (state.isAir() || state.getCollisionShape(level, cursor).isEmpty()) {
                        continue;
                    }

                    text.append(text.isEmpty() ? "" : " ")
                        .append(dx)
                        .append(',')
                        .append(dy)
                        .append(',')
                        .append(dz)
                        .append('=')
                        .append(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath());

                    if (!state.getValues().isEmpty()) {
                        text.append('[');
                        var first = true;

                        for (var entry : state.getValues().entrySet()) {
                            var name = entry.getKey().getName();

                            if (name.equals("waterlogged") || name.equals("distance") || name.equals("persistent")) {
                                continue;
                            }

                            text.append(first ? "" : ",").append(name).append('=').append(entry.getValue());
                            first = false;
                        }

                        text.append(']');
                    }
                }
            }
        }

        return text.isEmpty() ? "none" : text.toString();
    }

    private static String tag(Entity mob) {
        var type = BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType()).getPath();

        return String.format(
            "%s#%d @%d,%d,%d",
            type,
            mob.getId(),
            mob.getBlockX(),
            mob.getBlockY(),
            mob.getBlockZ()
        );
    }

    private SurfaceClimbDebug() {}
}
