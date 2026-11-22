package com.blib.api.common.pathfinding.v1.search;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.blib.api.common.pathfinding.v1.cache.TerrainClassificationCache;
import com.blib.api.common.pathfinding.v1.debug.DebugNodeEntry;
import com.blib.api.common.pathfinding.v1.debug.PathDebugBlockPos;
import com.blib.api.common.pathfinding.v1.debug.PathEdgeDebugType;
import com.blib.api.common.pathfinding.v1.debug.PathRejectionReason;
import com.blib.api.common.pathfinding.v1.debug.PathSearchDebugData;
import com.blib.api.common.pathfinding.v1.debug.PathSearchDebugRecorder;
import com.blib.api.common.pathfinding.v1.debug.PathSearchMode;
import com.blib.api.common.pathfinding.v1.debug.PathSearchOutcome;
import com.blib.api.common.pathfinding.v1.debug.PathSearchSnapshot;
import com.blib.api.common.pathfinding.v1.debug.PathSearchTermination;
import com.blib.api.common.pathfinding.v1.debug.PathSearchTimingPhase;
import com.blib.api.common.pathfinding.v1.debug.StableGroundDebugEntry;
import com.blib.api.common.pathfinding.v1.evaluator.TerrainEvaluator;
import com.blib.api.common.pathfinding.v1.evaluator.UnifiedTerrainEvaluator;
import com.blib.api.common.pathfinding.v1.feature.PathfindingFeature;
import com.blib.api.common.pathfinding.v1.feature.PathfindingFeatures;
import com.blib.api.common.pathfinding.v1.feature.PathfindingProfile;
import com.blib.api.common.pathfinding.v1.node.PathNode;
import com.blib.api.common.pathfinding.v1.path.BLibPath;
import com.blib.api.common.pathfinding.v1.terrain.TerrainType;
import com.blib.internal.common.perf.BLibPerfProfiler;

/**
 * A* pathfinding with optional two-level hierarchical search. When the section-corridor feature is enabled and a
 * {@link TerrainClassificationCache} is provided, the pathfinder first runs a fast section-level A* via
 * {@link SectionCorridorFinder} to identify a corridor of 16x16x16 sections, then runs the block-level A* restricted to
 * that corridor.
 */
public final class BLibPathFinder {

    private static final int MAX_NEIGHBORS = 256;

    private static final ExecutorService PATHFINDING_EXECUTOR = Executors.newFixedThreadPool(
        Math.max(1, Runtime.getRuntime().availableProcessors() / 2),
        runnable -> {
            var thread = new Thread(runnable, "BLib-Pathfinding");
            thread.setDaemon(true);
            return thread;
        }
    );

    private final TerrainEvaluator evaluator;

    private SearchConfig config;

    private PathfindingTuning tuning = PathfindingTuning.DEFAULT;

    private final @Nullable TerrainClassificationCache classificationCache;

    private final @Nullable SectionCorridorFinder corridorFinder;

    private @Nullable PathSearchSnapshot lastSearchSnapshot;

    private long lastFeatureUsageMask;

    // --- Pooled search data structures ---
    private final PriorityQueue<PathNode> openSet = new PriorityQueue<>();

    private final ArrayList<PathNode> closedNodes = new ArrayList<>();

    private final PathNode[] neighborBuffer = new PathNode[MAX_NEIGHBORS];

    private boolean debugEnabled;

    private boolean debugCaptureEnabled;

    private @Nullable Set<TerrainType> excludedTerrains;

    private PathfindingFeatures features = PathfindingProfile.LEGACY_PERMISSIVE.features();

    // ============================================================================================
    // ONE SEARCH AT A TIME (Sep 28) - see SearchTicket for the full story.
    // ============================================================================================
    // Every search on this pathfinder shares the open set, closed list, corridor seed and the evaluator's chunk
    // snapshot. quiesce() runs before anything touches that state and makes sure the previous background search has
    // actually LEFT, not merely been marked unwanted. Cheap when nothing is in flight: one volatile read.

    private static final Logger LOGGER = LoggerFactory.getLogger(BLibPathFinder.class);

    /**
     * How long a new search waits for a superseded one to stop. ⚠ It should never come close: the old search checks its
     * stop flag on every step and leaves within microseconds. This only guards against the unthinkable - and if it is
     * ever hit, the new search simply proceeds, which is exactly what EVERY search did before this existed, so the
     * worst case is never worse than the old behaviour. The chunk release is skipped in that case (see
     * searchGeneration).
     */
    private static final long ABANDON_WAIT_MILLIS = 250L;

    /** The ticket of the search running on THIS thread, so the search loops can see their own stop flag. */
    private static final ThreadLocal<SearchTicket> RUNNING_TICKET = new ThreadLocal<>();

    private static volatile boolean warnedSlowAbandon;

    private volatile @Nullable SearchTicket inFlightSearch;

    /**
     * Bumped every time a new search begins preparing. A background search releases the chunk snapshot on exit ONLY if
     * this has not moved since it was dispatched - i.e. nothing newer can be using the snapshot. A superseded search
     * therefore never releases; the new search's own prepare resets the snapshot anyway.
     */
    private volatile long searchGeneration;

    public BLibPathFinder(TerrainEvaluator evaluator, SearchConfig config) {
        this(evaluator, config, null);
    }

    public BLibPathFinder(TerrainEvaluator evaluator, SearchConfig config, @Nullable TerrainClassificationCache classificationCache) {
        this.evaluator = evaluator;
        this.config = Objects.requireNonNull(config, "config");
        this.classificationCache = classificationCache;
        this.corridorFinder = classificationCache != null
            ? new SectionCorridorFinder(classificationCache, evaluator, this::getTuning)
            : null;
    }

    public void setExcludedTerrains(@Nullable Set<TerrainType> excludedTerrains) {
        quiesce();
        this.excludedTerrains = excludedTerrains;
    }

    /**
     * Positions of the path this entity is already following, packed with {@link BlockPos#asLong}.
     * <p>
     * ⚠ Empty for every search that is not a replan, and the emptiness check is the first thing the hot loop tests, so
     * a first-time search pays one {@code isEmpty()} per edge and nothing else.
     */
    private final LongOpenHashSet preferredCorridor = new LongOpenHashSet();

    /**
     * Tells the next search which route the entity is already committed to, so it prefers to keep that shape.
     * <p>
     * ⚠ Only the nodes from the current index onward are seeded. Seeding the whole path would discount the ground
     * ALREADY WALKED, which is a bias toward going backwards — the opposite of what this is for.
     */
    public void setPreferredCorridor(@Nullable BLibPath path) {
        quiesce();
        preferredCorridor.clear();

        if (path == null) {
            return;
        }

        for (var index = Math.max(0, path.getCurrentNodeIndex()); index < path.getNodeCount(); index++) {
            var node = path.getNode(index);
            preferredCorridor.add(BlockPos.asLong(node.getX(), node.getY(), node.getZ()));
        }
    }

    public void clearPreferredCorridor() {
        quiesce();
        preferredCorridor.clear();
    }

    public void setFeatures(PathfindingFeatures features) {
        quiesce();
        this.features = features;
    }

    public SearchConfig getSearchConfig() {
        return config;
    }

    public void setSearchConfig(SearchConfig config) {
        this.config = Objects.requireNonNull(config, "config");
    }

    public PathfindingTuning getTuning() {
        return tuning;
    }

    public void setTuning(PathfindingTuning tuning) {
        this.tuning = Objects.requireNonNull(tuning, "tuning");
    }

    public void setDebugCaptureEnabled(boolean debugCaptureEnabled) {
        this.debugCaptureEnabled = debugCaptureEnabled;
    }

    // ---------------------------------------------------------------- surface climbing (Nov 9)

    /**
     * Nov 9 - whether the next searches may run a climbing pass. Off until the mob turns it on (through
     * {@code PathNavigator.setSurfaceClimbAllowed}), and it does nothing unless the evaluator's config can climb. Read
     * on the thread that starts a search, before any background work.
     */
    private volatile boolean surfaceClimbAllowed;

    /** A target this many blocks or more above the start may justify a climb over a long walk round. */
    private static final int SURFACE_DETOUR_MIN_RISE = 2;

    /** A walking route this many times longer than the straight line to a target above is worth trying to climb. */
    private static final double SURFACE_DETOUR_RATIO = 2.0;

    /** Node budget of a climbing pass, as a multiple of the ordinary one. */
    private static final int SURFACE_PASS_BUDGET_MULTIPLIER = 4;

    /** The climbing pass's budget multiplier for a search on the server thread. */
    private static final int SYNC_SURFACE_PASS_BUDGET_MULTIPLIER = 2;

    /** The least nodes a climbing search on the background thread may use. */
    private static final int MIN_ASYNC_SURFACE_PASS_NODES = 8000;

    /** A partial climbing route must end this much closer to the target than the partial walk to be preferred. */
    private static final double SURFACE_PARTIAL_ADVANTAGE = 2.0;

    /** Blocks added to the straight line before the ratio applies, so short hops round a corner never count. */
    private static final double SURFACE_DETOUR_SLACK = 4.0;

    /**
     * Allows or forbids the climbing pass for this pathfinder's next searches.
     *
     * @param allowed true to allow climbing where the evaluator's config permits it
     */
    public void setSurfaceClimbAllowed(boolean allowed) {
        this.surfaceClimbAllowed = allowed;
    }

    /**
     * Nov 9 - whether the next searches aim AT a hold on a wall or ceiling (the target cell, or the nearest hold within
     * three blocks above or below it) rather than at the floor. Only takes effect while climbing is allowed; the
     * climbing pass then runs on its own, and the ordinary search is the fallback if no hold can be reached.
     */
    private volatile boolean surfaceGoalPreferred;

    /**
     * Sets whether the next searches aim at a hold on a wall or ceiling. See {@link #surfaceGoalPreferred}.
     *
     * @param preferred true to aim at a hold
     */
    public void setSurfaceGoalPreferred(boolean preferred) {
        this.surfaceGoalPreferred = preferred;
    }

    /** {@return whether the next searches aim at a hold on a wall or ceiling} */
    public boolean isSurfaceGoalPreferred() {
        return surfaceGoalPreferred;
    }

    /** Nov 10 - the climb-log tag of the mob this pathfinder plans for while it is watched, else null. */
    private volatile @Nullable String climbDebugTag;

    private volatile int climbDebugEntityId;

    /**
     * Nov 10 - turns climb logging on or off for this pathfinder's searches. Set on the main thread (the navigator asks
     * {@code SurfaceClimbDebug.tagIfWatched}); read by searches on any thread.
     *
     * @param tag      the mob's log tag, or null when nobody is watching it
     * @param entityId the mob's entity id
     */
    public void setClimbDebugTag(@Nullable String tag, int entityId) {
        this.climbDebugTag = tag;
        this.climbDebugEntityId = entityId;
    }

    private void climbLog(String event) {
        var tag = climbDebugTag;

        if (tag != null) {
            com.blib.api.common.pathfinding.v1.movement.SurfaceClimbDebug.write(tag, climbDebugEntityId, event);
        }
    }

    private static String describe(@Nullable BLibPath path) {
        if (path == null) {
            return "none";
        }

        var nodes = path.getNodes();
        var end = nodes.isEmpty() ? null : nodes.getLast();
        var surfaceSteps = 0;

        for (var node : nodes) {
            if (node.isSurface()) {
                surfaceSteps++;
            }
        }

        return (path.isReached() ? "reached" : "partial") + " (" + nodes.size() + " steps, " + surfaceSteps + " on walls"
            + (end == null ? "" : ", ends " + end.getX() + "," + end.getY() + "," + end.getZ() + " " + end.getTerrainType())
            + ")";
    }

    /** Nov 10 - the level an aquatic mob prefers to swim at, or {@link Integer#MIN_VALUE}; see setter. */
    private volatile int preferredSwimLevel = Integer.MIN_VALUE;

    /**
     * Nov 10 - sets the level an aquatic mob prefers to swim at (its hive's), or {@link Integer#MIN_VALUE} for none.
     *
     * @param y the preferred feet Y
     */
    public void setPreferredSwimLevel(int y) {
        this.preferredSwimLevel = y;
    }

    /** {@return the two-node straight swim when it works, else null} Also hands the evaluator the preferred level. */
    private @Nullable BLibPath tryDirectSwim(BlockPos startPos, BlockPos targetPos) {
        if (!(evaluator instanceof UnifiedTerrainEvaluator unified)) {
            return null;
        }

        unified.setPreferredSwimLevel(preferredSwimLevel);
        var nodes = unified.tryDirectSwim(startPos, targetPos);

        return nodes != null ? new BLibPath(nodes, true) : null;
    }

    /** {@return whether the climbing pass is currently allowed} */
    public boolean isSurfaceClimbAllowed() {
        return surfaceClimbAllowed;
    }

    /** {@return the evaluator, if climbing is both allowed now and possible for this mob; else null} */
    private @Nullable UnifiedTerrainEvaluator activeSurfaceEvaluator() {
        return surfaceClimbAllowed && evaluator instanceof UnifiedTerrainEvaluator unified && unified.canClimbSurfaces()
            ? unified
            : null;
    }

    /**
     * Picks between the ordinary result and the climbing pass's.
     * <p>
     * The climbing search contains every ordinary move too, so when it reaches the target its route is never worse. If
     * that route never actually leaves the floor, the ordinary one is kept, so a mob that did not need to climb follows
     * exactly the route it would have before. A climbing route that does NOT reach the target is only used when there
     * is nothing else, and only if it ends standing - never a partial route that leaves the mob hanging on a wall.
     */
    private static @Nullable BLibPath chooseSurfaceResult(
        @Nullable BLibPath groundPath,
        @Nullable BLibPath surfacePath,
        BlockPos targetPos
    ) {
        if (surfacePath == null) {
            return groundPath;
        }

        if (surfacePath.isReached()) {
            if (groundPath != null && groundPath.isReached() && !leavesTheFloor(surfacePath)) {
                return groundPath;
            }

            return surfacePath;
        }

        // Nov 10 - neither reaches. [tester] xenos stood at the foot of a cliff "not recognizing they can climb": a
        // partial walk that ends at the base always beat a partial climb that got halfway up. Now the one that ends
        // nearer the target wins, the climb by a clear margin - so each re-plan takes it further up, and it stops
        // short only when climbing gets it no closer than walking.
        if (surfacePath.getNodes().isEmpty()) {
            return groundPath;
        }

        if (groundPath == null || groundPath.getNodes().isEmpty()) {
            return surfacePath;
        }

        // ⚠ Nov 10 (second log) - A CLIMB THAT DOES NOT ARRIVE AND ENDS HANGING ON A WALL IS A DEAD END, NOT PROGRESS.
        // That
        // was the drone climbing the temple's inner wall to the underside of its roof: nearer the marine above in a
        // straight line, and no way on from there. A partial climb now wins only if it ends standing somewhere.
        if (surfacePath.getNodes().getLast().isSurface()) {
            return groundPath;
        }

        return endDistanceToTarget(surfacePath, targetPos) + SURFACE_PARTIAL_ADVANTAGE < endDistanceToTarget(groundPath, targetPos)
            ? surfacePath
            : groundPath;
    }

    private static double endDistanceToTarget(BLibPath path, BlockPos target) {
        var end = path.getNodes().getLast();
        var dx = (double) (end.getX() - target.getX());
        var dy = (double) (end.getY() - target.getY());
        var dz = (double) (end.getZ() - target.getZ());

        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static boolean leavesTheFloor(BLibPath path) {
        for (var node : path.getNodes()) {
            if (node.isSurface() || node.isMantle()) {
                return true;
            }
        }

        return false;
    }

    /**
     * The two-pass search for a mob allowed to climb.
     * <p>
     * Standing: the ordinary search first; the climbing pass only if {@link #wantsSurfacePass} says it is the way to
     * the target. Already clinging to a wall or ceiling: the climbing pass first - an ordinary search from mid-air can
     * only plan a fall, and a "reached" route that starts by letting go would drop the mob off every wall it climbs -
     * and the ordinary search only if climbing finds no complete route.
     */
    private @Nullable BLibPath searchWithClimbing(
        UnifiedTerrainEvaluator climber,
        BlockPos startPos,
        BlockPos targetPos,
        @Nullable Set<Long> corridor,
        PathSearchMode mode,
        @Nullable SearchTicket ticket
    ) {
        var path = searchWithClimbingUnremembered(climber, startPos, targetPos, corridor, mode, ticket);

        if (path != null && path.isReached() && leavesTheFloor(path)) {
            climbGoal = targetPos.asLong();
            climbGoalSearchesLeft = CLIMB_GOAL_REMEMBERED_SEARCHES;
        } else if (climbGoalSearchesLeft > 0) {
            climbGoalSearchesLeft--;
        }

        return path;
    }

    /**
     * The goal of the last route that climbed, and how many more searches near it go straight to the climbing pass. A
     * chase re-plans every few ticks; once a climb is the answer, running the ordinary search first each time only to
     * watch it fail again would double the cost of the whole chase.
     */
    private long climbGoal = Long.MIN_VALUE;

    private int climbGoalSearchesLeft;

    /** How many searches near the last climbed-to goal skip the ordinary pass. */
    private static final int CLIMB_GOAL_REMEMBERED_SEARCHES = 8;

    /** How far, per axis, a target may have moved and still count as the same climbed-to goal. */
    private static final int CLIMB_GOAL_RADIUS = 4;

    private boolean nearClimbGoal(BlockPos targetPos) {
        return climbGoalSearchesLeft > 0
            && Math.abs(BlockPos.getX(climbGoal) - targetPos.getX()) <= CLIMB_GOAL_RADIUS
            && Math.abs(BlockPos.getY(climbGoal) - targetPos.getY()) <= CLIMB_GOAL_RADIUS
            && Math.abs(BlockPos.getZ(climbGoal) - targetPos.getZ()) <= CLIMB_GOAL_RADIUS;
    }

    private @Nullable BLibPath searchWithClimbingUnremembered(
        UnifiedTerrainEvaluator climber,
        BlockPos startPos,
        BlockPos targetPos,
        @Nullable Set<Long> corridor,
        PathSearchMode mode,
        @Nullable SearchTicket ticket
    ) {
        // Nov 9 - going TO a hold (the ceiling above its prey): the climbing pass aimed at that hold, the ordinary
        // search
        // only if no hold can be reached - then the mob at least gets under it.
        if (surfaceGoalPreferred) {
            var holdPath = searchSurfacePass(climber, startPos, targetPos, true);

            if ((holdPath != null && holdPath.isReached()) || (ticket != null && ticket.shouldStop())) {
                climbLog("search to a hold at " + targetPos.toShortString() + ": climb " + describe(holdPath));
                return holdPath;
            }

            var walk = searchBlocks(startPos, targetPos, corridor, mode, false);
            var chosen = chooseSurfaceResult(walk, holdPath, targetPos);
            climbLog(
                "search to a hold at " + targetPos.toShortString() + ": climb " + describe(holdPath) + ", walk "
                    + describe(walk) + " -> " + (chosen == holdPath ? "CLIMB" : "WALK")
            );
            return chosen;
        }

        // 🚨 Nov 10 - ONE SEARCH, NOT TWO. Lesson taken from AzureCortex (Ovomorphosis's pathfinder, MIT), whose
        // crawlers
        // do not get stuck on the same buildings: its A* has wall moves in the graph from the start, priced a little
        // above
        // walking, and lets the costs decide. This used to run a walking search first and the climbing pass only when a
        // rule said the walk was not good enough - and every edge between the two (walk partial vs climb partial,
        // detour
        // ratios, which one to keep) was a place a xenomorph could end up circling the foot of a temple. The climbing
        // pass already contains every walking move, so it is now THE search whenever climbing is allowed: a route that
        // never needs a wall comes out as a walk, one that does comes out as a climb, from the same graph.
        var dx = (double) (targetPos.getX() - startPos.getX());
        var dz = (double) (targetPos.getZ() - startPos.getZ());

        if (Math.sqrt(dx * dx + dz * dz) > climber.getSurfaceConfig().maxRange()) {
            // Beyond climbing range: the ordinary long-distance search; the climb is planned once it is near.
            return searchBlocks(startPos, targetPos, corridor, mode, false);
        }

        // 🚨 Nov 10 (perf report, 24 drones) - ON THE SERVER THREAD, WALK FIRST. The server-thread searches had become
        // the heaviest thing a xenomorph does: 93 in a minute at 13.9 ms each, 90% of it generating neighbours - the
        // climbing pass costs ~14.5 us a node against a few us for a walk, and these were ground chases (a target level
        // with the xenomorph, so the chase may dig, so the search runs on the server thread) that never needed a wall.
        // There, the walk goes first and the climbing pass runs only when the walk does not arrive: a chase across open
        // ground pays walking prices again, and one that needs a wall still gets it. In the background, where the cost
        // is off the server tick, the single combined search stays (see above).
        if (RUNNING_TICKET.get() == null) {
            var walk = searchBlocks(startPos, targetPos, corridor, mode, false);

            if (walk != null && walk.isReached()) {
                var over = breaksBlocks(walk) ? wayOverInsteadOfDig(climber, startPos, targetPos) : null;

                if (over != null) {
                    climbLog(
                        "search to " + targetPos.toShortString() + " (server thread): the walk breaks blocks ("
                            + describe(walk) + "); a way over without digging - " + describe(over) + " -> CLIMB"
                    );
                    return over;
                }

                climbLog(
                    "search to " + targetPos.toShortString() + " (server thread): walk " + describe(walk)
                        + (breaksBlocks(walk) ? " - breaks blocks, no way over found" : "")
                );
                return walk;
            }

            // Nov 12 - a chase already on the long way round stays on it (see searchBackFromTarget).
            var remembered = followRememberedWayRound(climber, startPos, targetPos);

            if (remembered != null) {
                return remembered;
            }

            var climb = standingEnd(searchSurfacePass(climber, startPos, targetPos), targetPos);

            // Nov 12 - a climb that arrives by breaking something (a climber may now dig where it climbs): over before
            // through here too - one short look, digging off, for a climb that arrives without.
            if (climb != null && climb.isReached() && breaksBlocks(climb)) {
                var over = wayOverInsteadOfDig(climber, startPos, targetPos);

                if (over != null) {
                    climbLog(
                        "search to " + targetPos.toShortString() + " (server thread): the climb breaks blocks ("
                            + describe(climb) + "); a way without digging - " + describe(over) + " -> CLIMB"
                    );
                    return over;
                }
            }

            // ⚠ Nov 10 - when NEITHER arrives, the one that ends NEARER the target wins (the climb on a tie). This used
            // to
            // take the walk whenever the climb fell short - and for a climber already up a tree beside its prey, a walk
            // that does not arrive is a route back DOWN to wherever walking gets closest. [tester] praetorians "managed
            // to
            // get to the marine, but instead of leveling themselves on the leaves to attack they often simply crawled
            // back down the tree".
            var chosen = climb == null || climb.getNodes().isEmpty()
                ? walk
                : walk == null || walk.getNodes().isEmpty() || climb.isReached()
                    ? climb
                    : endDistanceSqr(climb, targetPos) <= endDistanceSqr(walk, targetPos) ? climb : walk;
            climbLog(
                "search to " + targetPos.toShortString() + " (server thread): walk " + describe(walk) + ", climb "
                    + describe(climb) + (climb != null && breaksBlocks(climb) ? " by breaking blocks" : "")
                    + " -> " + (chosen == climb ? "CLIMB" : "WALK")
            );

            return noRetreat(chosen, startPos, targetPos);
        }

        // Nov 12 - a chase that already found the long way round follows it (see searchBackFromTarget).
        var remembered = followRememberedWayRound(climber, startPos, targetPos);

        if (remembered != null) {
            return remembered;
        }

        // A target that has only shifted from where the way round led: the search from here fell short last time and
        // will again, so the search back from the target goes first.
        var backFirst = within(wayRoundGoal, targetPos, CLIMB_GOAL_RADIUS * 2);

        if (backFirst) {
            var round = searchBackFromTarget(climber, startPos, targetPos);

            if (round != null) {
                return round;
            }

            wayRoundGoal = Long.MIN_VALUE;
        }

        var path = searchSurfacePass(climber, startPos, targetPos);

        if ((path == null || !path.isReached()) && !backFirst && (ticket == null || !ticket.shouldStop())) {
            var round = searchBackFromTarget(climber, startPos, targetPos);

            if (round != null) {
                return round;
            }
        }

        path = standingEnd(path, targetPos);
        climbLog("search to " + targetPos.toShortString() + ": " + describe(path));

        return noRetreat(path, startPos, targetPos);
    }

    /**
     * 🚨 Nov 10 - AN UNFINISHED ROUTE THAT LEADS AWAY IS NOT A ROUTE. [log, praetorians and crushers on the temple] a
     * praetorian holding the wall at 479,94,25, its prey on the roof at 491,105,30, was handed "partial (16 steps, 4 on
     * walls, ends 489,87,30 GROUND)" - and let go: "dropping to the route below". Seven blocks DOWN, for a route that
     * does not arrive. Then a search that did arrive sent it back up; then another partial dropped it again. That is
     * the [tester] "instead of leveling themselves to attack they often simply crawled back down". A route that falls
     * short is only worth following if it ends nearer the target than the mob already is. One that does not is thrown
     * away: the mob holds where it is (on its wall, on its ledge) and the next search - its prey moves, a route opens -
     * takes it on from there.
     *
     * @return the path, or null when it falls short and gains nothing
     */
    private @Nullable BLibPath noRetreat(@Nullable BLibPath path, BlockPos startPos, BlockPos targetPos) {
        if (path == null || path.isReached() || path.getNodes().isEmpty()) {
            return path;
        }

        var dx = (double) (startPos.getX() - targetPos.getX());
        var dy = (double) (startPos.getY() - targetPos.getY());
        var dz = (double) (startPos.getZ() - targetPos.getZ());
        var from = Math.sqrt(dx * dx + dy * dy + dz * dz);
        var to = Math.sqrt(endDistanceSqr(path, targetPos));

        if (to > from - RETREAT_MIN_GAIN) {
            climbLog(
                "search to " + targetPos.toShortString() + ": that route falls short and ends no nearer ("
                    + String.format(java.util.Locale.ROOT, "%.1f", to) + " blocks from the target, "
                    + String.format(java.util.Locale.ROOT, "%.1f", from) + " now) - staying put"
            );
            return null;
        }

        return path;
    }

    /** How much nearer its target (in blocks) an unfinished route must end than where the mob is, to be followed. */
    private static final double RETREAT_MIN_GAIN = 1.0;

    /**
     * {@return the route, cut back to its last standing step if it stops short of the target hanging on a wall} A route
     * that does not arrive is followed to its end and then searched again from there, so its end has to be somewhere a
     * body can wait: the last floor it reached, not a hold on a wall that leads nowhere (the inside of a closed room's
     * wall, the underside of a roof). A route that arrives, or never stood anywhere after its start, is kept.
     */
    private static @Nullable BLibPath standingEnd(@Nullable BLibPath path, BlockPos targetPos) {
        if (path == null || path.isReached() || path.getNodes().isEmpty() || !path.getNodes().getLast().isSurface()) {
            return path;
        }

        var nodes = path.getNodes();

        for (var index = nodes.size() - 1; index > 0; index--) {
            if (!nodes.get(index).isSurface()) {
                // ⚠ Nov 10 - unless the climb beyond that floor gets it much nearer its target. Cutting every
                // unfinished
                // climb back to the last floor meant a target with nowhere to STAND beside it (a marine in a tree, for
                // a praetorian four blocks tall) was never climbed to at all, or was climbed to and then left: the cut
                // route ended back on the ground. A hold on the wall a few blocks from its prey is where a xenomorph
                // should be - it can strike from there. Only a climb that gains little is still cut back.
                var standing = nodes.get(index);
                var sx = (double) (standing.getX() - targetPos.getX());
                var sy = (double) (standing.getY() - targetPos.getY());
                var sz = (double) (standing.getZ() - targetPos.getZ());
                var standingDistance = Math.sqrt(sx * sx + sy * sy + sz * sz);

                if (Math.sqrt(endDistanceSqr(path, targetPos)) + HANGING_END_GAIN <= standingDistance) {
                    return path;
                }

                return new BLibPath(new ArrayList<>(nodes.subList(0, index + 1)), false);
            }
        }

        return path;
    }

    /** How much nearer its target (in blocks) an unfinished climb must end than its last floor to be kept whole. */
    private static final double HANGING_END_GAIN = 4.0;

    /** {@return how far a route's last step is from the target, squared, in blocks} */
    private static double endDistanceSqr(BLibPath path, BlockPos targetPos) {
        var end = path.getNodes().getLast();
        var dx = (double) (end.getX() - targetPos.getX());
        var dy = (double) (end.getY() - targetPos.getY());
        var dz = (double) (end.getZ() - targetPos.getZ());

        return dx * dx + dy * dy + dz * dz;
    }

    /** Runs the climbing pass. The caller has already run the ordinary pass on the same prepared evaluator. */
    private @Nullable BLibPath searchSurfacePass(UnifiedTerrainEvaluator climber, BlockPos startPos, BlockPos targetPos) {
        return searchSurfacePass(climber, startPos, targetPos, false);
    }

    private @Nullable BLibPath searchSurfacePass(
        UnifiedTerrainEvaluator climber,
        BlockPos startPos,
        BlockPos targetPos,
        boolean surfaceGoal
    ) {
        climber.beginSurfacePass(surfaceGoal);
        var ordinaryConfig = config;

        // Nov 10 - [tester] "some dont recognize they can climb". A climbing search is a search over a wall's face as
        // well as the floor, and with the ordinary budget it spent it all wandering the foot of the cliff and ended
        // there. The climbing pass now gets twice the budget and a heuristic that leans hard toward closing the height
        // gap, so it goes UP the face first. It only runs when climbing is already the answer, so it stays rare.
        // ⚠ Nov 10 (second log) - NO LONGER WEIGHTED TOWARD HEIGHT. Leaning the search hard upward sent drones inside
        // the jungle temple straight up its INNER walls to the underside of the roof - a dead end - and the whole
        // budget
        // went there before the way out through the doorway was ever tried: [log] "climb partial (11 steps, 11 on
        // walls, ends 493,95,30 SURFACE)" for a marine on the roof at y 105. A plain search with a bigger budget finds
        // the doorway, then the outside face.
        config = new SearchConfig(
            // On the background thread the bigger budget is free; on the server thread (a chase re-plan, a stuck
            // re-plan, any block-breaking search) it would be a lag spike per xenomorph, so half of it there.
            // Nov 10 - and never below a floor: AzureCortex searches up to 12 000 nodes for its crawlers, and a climb
            // up a temple from inside it needs thousands - a budget scaled off a short follow range ran out first.
            // ⚠ Nov 10 (perf report) - no floor on the server thread. A failed search spends its whole budget, and the
            // 3 000-node floor made every failed climbing search there cost 30 ms of server tick. Climbing chases now
            // run in the background (the chase stops asking to dig when its target is above it), so a climbing search
            // on the server thread is the rare one; it gets the plain doubled budget.
            RUNNING_TICKET.get() != null
                ? Math.max(ordinaryConfig.maxSearchNodes() * SURFACE_PASS_BUDGET_MULTIPLIER, MIN_ASYNC_SURFACE_PASS_NODES)
                : ordinaryConfig.maxSearchNodes() * SYNC_SURFACE_PASS_BUDGET_MULTIPLIER,
            ordinaryConfig.heuristicWeight(),
            // Nov 12 - a route is built back from its end and cut at this many steps, so a longer one LOST ITS START:
            // the mob was handed the last 128 steps of a climb whose first step was somewhere it was not. A climb up
            // and round something tall is easily longer than a walk across a room.
            Math.max(ordinaryConfig.maxPathLength(), SURFACE_PASS_MAX_PATH_LENGTH),
            ordinaryConfig.elevationWeight()
        );

        try {
            // No section corridor: the corridor is built from walkable ground and would forbid the climb itself.
            return searchBlocks(startPos, targetPos, null, PathSearchMode.DIRECT, false);
        } finally {
            config = ordinaryConfig;
            climber.endSurfacePass();
        }
    }

    /** The most steps a climbing route may have. */
    private static final int SURFACE_PASS_MAX_PATH_LENGTH = 384;

    // ------------------------------------------------------------ Nov 12: over before through; the way round

    /** Nodes the look for a way OVER gets, on the server thread, before a route that breaks blocks is taken. */
    private static final int CLIMB_BEFORE_DIG_NODES = 600;

    /** How many searches near a goal keep the dig once no way over it was found. */
    private static final int DIG_STANDS_SEARCHES = 8;

    private long digStandsGoal = Long.MIN_VALUE;

    private int digStandsSearchesLeft;

    /** {@return whether following this route means breaking a block} */
    private static boolean breaksBlocks(BLibPath path) {
        for (var node : path.getNodes()) {
            if (node.requiresBlockBreaking()) {
                return true;
            }
        }

        return false;
    }

    private static boolean within(long cell, BlockPos pos, int radius) {
        return cell != Long.MIN_VALUE
            && Math.abs(BlockPos.getX(cell) - pos.getX()) <= radius
            && Math.abs(BlockPos.getY(cell) - pos.getY()) <= radius
            && Math.abs(BlockPos.getZ(cell) - pos.getZ()) <= radius;
    }

    /**
     * 🚨 Nov 12 - OVER BEFORE THROUGH. [tester] "fences continue to be a foil ... even when sitting there it takes them
     * a while to even consider breaking them to get inside". [log] a warrior standing on the rim outside a watchtower's
     * railing: "(server thread): walk reached (4 steps, 0 on walls)" - a route THROUGH the fence, to be dug - while the
     * fence was a hop high. On the server thread the walk goes first, and a walk that digs is still a walk that
     * arrives, so the climb was never looked at. [stated priority: walk > leap > climb > dig.]
     * <p>
     * A walk that breaks blocks now gives a climbing pass one short look first - with digging off, so it can only
     * answer with a way over or round - and the dig is kept only if that finds nothing. Short: a way over a fence is a
     * few steps away or it is not there, and a failed search spends its whole allowance on the server tick. And once it
     * has found nothing, the next few searches near that goal keep the dig without asking again.
     * </p>
     *
     * @return a route that arrives without breaking anything, or null to keep the dig
     */
    private @Nullable BLibPath wayOverInsteadOfDig(UnifiedTerrainEvaluator climber, BlockPos startPos, BlockPos targetPos) {
        if (digStandsSearchesLeft > 0 && within(digStandsGoal, targetPos, CLIMB_GOAL_RADIUS)) {
            digStandsSearchesLeft--;
            return null;
        }

        climber.beginSurfacePass(false);
        climber.setDiggingSuppressed(true);
        var ordinaryConfig = config;
        config = new SearchConfig(
            Math.min(CLIMB_BEFORE_DIG_NODES, ordinaryConfig.maxSearchNodes() * SYNC_SURFACE_PASS_BUDGET_MULTIPLIER),
            ordinaryConfig.heuristicWeight(),
            Math.max(ordinaryConfig.maxPathLength(), SURFACE_PASS_MAX_PATH_LENGTH),
            ordinaryConfig.elevationWeight()
        );

        BLibPath over;

        try {
            over = searchBlocks(startPos, targetPos, null, PathSearchMode.DIRECT, false);
        } finally {
            config = ordinaryConfig;
            climber.setDiggingSuppressed(false);
            climber.endSurfacePass();
        }

        if (over != null && over.isReached() && !breaksBlocks(over)) {
            digStandsSearchesLeft = 0;
            return over;
        }

        digStandsGoal = targetPos.asLong();
        digStandsSearchesLeft = DIG_STANDS_SEARCHES;

        return null;
    }

    /**
     * The blocks a search is held to while it plans along a way round found from the far end, or null. Read by the
     * search loop; set and cleared around one search on the thread running it.
     */
    private @Nullable java.util.Set<Long> wayRoundLimit;

    /** The last way round found, kept for the re-plans of the same chase; and the target it leads to. */
    private @Nullable java.util.Set<Long> wayRound;

    private long wayRoundGoal = Long.MIN_VALUE;

    private int wayRoundUsesLeft;

    /** Searches still to pass before the next search back from a target, after ones that found nothing. */
    private int backSearchSkips;

    private int backSearchFailures;

    /** The target the count of failed searches back belongs to. */
    private long backSearchGoal = Long.MIN_VALUE;

    /** How far (per axis, in blocks) a target may move and its remembered way round still be tried. */
    private static final int WAY_ROUND_GOAL_RADIUS = 2;

    /** How many re-plans a remembered way round serves before it is looked for afresh. */
    private static final int WAY_ROUND_USES = 400;

    /** The most steps the search back from a target may run to. */
    private static final int BACK_SEARCH_MAX_PATH_LENGTH = 2048;

    /** The steps nearest the target that get a wider margin, so a target that shifts a block is still inside it. */
    private static final int WAY_ROUND_GOAL_END_STEPS = 8;

    /** The most searches skipped between two searches back that found nothing. */
    private static final int BACK_SEARCH_MAX_SKIPS = 32;

    /**
     * 🚨 Nov 12 - THE LONG WAY ROUND, FOUND FROM THE FAR END. [tester] in the city "they all bunch up like roaches atop
     * that singular building with literally no where else to go once they reach its apex ... they all pay no mind to
     * the longer more successful path and remain deadset on the dead-end building thats closer to the elevated marine".
     * [log] 752 searches to a marine on a mesa at 1390,92,29: every one "partial", every one ending at the top corner
     * of the building across the street, twelve blocks short. Not one arrived - though in the session before,
     * xenomorphs that happened to start on the mesa's far side climbed it to him.
     * <p>
     * A search works outward from the mob toward its target, nearest-looking first. A building beside the target looks
     * nearer than a street that leads away from it, and a building is a great many holds: the search's whole allowance
     * went on its walls, floors and roof before the mesa's foot was ever tried. From the TARGET the same search has
     * almost nowhere to go wrong: a marine up on something is on a small island of rock, and the only ways off it are
     * the ways up to it.
     * </p>
     * <p>
     * So when the search from the mob falls short, one runs back from the target to the mob, using only moves that work
     * in both directions (UnifiedTerrainEvaluator.setTwoWayMovesOnly: steps and climbs - no drops, leaps, hops or
     * digging). What it finds is not handed out: it is a strip of blocks, and the ordinary forward search is run again
     * held to that strip, so the route the mob follows is planned exactly as every other route is. The strip is kept
     * for the chase's re-plans, which then cost a few hundred nodes instead of thousands. Background thread only.
     * </p>
     *
     * @return a route that arrives, or null (nothing found, or not looked for this time)
     */
    private @Nullable BLibPath searchBackFromTarget(UnifiedTerrainEvaluator climber, BlockPos startPos, BlockPos targetPos) {
        // (second review pass) The wait after searches that found nothing belongs to the target they were for: a new
        // target somewhere else starts with a clean count, not with the last one's thirty-two searches to sit out.
        if (!within(backSearchGoal, targetPos, CLIMB_GOAL_RADIUS * 2)) {
            backSearchGoal = targetPos.asLong();
            backSearchSkips = 0;
            backSearchFailures = 0;
        }

        if (backSearchSkips > 0) {
            backSearchSkips--;
            return null;
        }

        java.util.Set<Long> strip = null;
        var steps = 0;
        var ordinaryConfig = config;
        config = new SearchConfig(
            Math.max(ordinaryConfig.maxSearchNodes() * SURFACE_PASS_BUDGET_MULTIPLIER, MIN_ASYNC_SURFACE_PASS_NODES),
            ordinaryConfig.heuristicWeight(),
            BACK_SEARCH_MAX_PATH_LENGTH,
            ordinaryConfig.elevationWeight()
        );
        climber.beginSurfacePass(false);
        climber.setTwoWayMovesOnly(true);

        try {
            // The same two ends the forward search has, the other way round.
            var start = evaluator.getStartNode(startPos);
            var mobCell = new BlockPos(start.getX(), start.getY(), start.getZ());
            var goal = evaluator.getGoalNode(mobCell, targetPos);
            var targetCell = new BlockPos(goal.getX(), goal.getY(), goal.getZ());

            climber.beginSurfacePass(false);

            var back = searchBlocks(targetCell, mobCell, null, PathSearchMode.DIRECT, false);

            if (back != null && back.isReached() && !back.getNodes().isEmpty()) {
                var nodes = back.getNodes();
                steps = nodes.size();
                strip = new java.util.HashSet<>(steps * 32);

                // The search back may end on the floor under a mob that is up a wall above it (its end is resolved
                // like any target's): the blocks between the two belong to the way as well.
                var last = nodes.getLast();

                if (Math.abs(last.getX() - mobCell.getX()) <= 2 && Math.abs(last.getZ() - mobCell.getZ()) <= 2) {
                    var low = Math.min(last.getY(), mobCell.getY());
                    var high = Math.max(last.getY(), mobCell.getY());

                    for (var y = low - 1; y <= high + 1; y++) {
                        for (var dx = -2; dx <= 2; dx++) {
                            for (var dz = -2; dz <= 2; dz++) {
                                strip.add(BlockPos.asLong(mobCell.getX() + dx, y, mobCell.getZ() + dz));
                            }
                        }
                    }
                }

                for (var index = 0; index < steps; index++) {
                    var node = nodes.get(index);
                    var margin = index < WAY_ROUND_GOAL_END_STEPS ? 2 : 1;

                    for (var dx = -margin; dx <= margin; dx++) {
                        for (var dy = -margin; dy <= margin; dy++) {
                            for (var dz = -margin; dz <= margin; dz++) {
                                strip.add(BlockPos.asLong(node.getX() + dx, node.getY() + dy, node.getZ() + dz));
                            }
                        }
                    }
                }
            }
        } finally {
            config = ordinaryConfig;
            climber.setTwoWayMovesOnly(false);
            climber.endSurfacePass();
        }

        var path = strip == null ? null : searchAlongWayRound(climber, startPos, targetPos, strip);
        var stopTicket = RUNNING_TICKET.get();

        if (path == null && stopTicket != null && stopTicket.shouldStop()) {
            return null; // superseded, not failed
        }

        if (path == null) {
            backSearchFailures = Math.min(backSearchFailures + 1, 5);
            backSearchSkips = Math.min(BACK_SEARCH_MAX_SKIPS, 2 << backSearchFailures);
            climbLog(
                "search to " + targetPos.toShortString() + ": searched back from the target - "
                    + (strip == null ? "nothing leads from it to here" : "a way (" + steps + " steps) that cannot be followed forwards")
                    + "; not trying again for " + backSearchSkips + " searches"
            );
            return null;
        }

        backSearchFailures = 0;
        wayRound = strip;
        wayRoundGoal = targetPos.asLong();
        wayRoundUsesLeft = WAY_ROUND_USES;
        climbLog(
            "search to " + targetPos.toShortString() + ": the direct search fell short; searched back from the target and found"
                + " a way round - " + describe(path)
        );

        return path;
    }

    /** {@return a route that arrives, planned forwards but only through these blocks; or null} */
    private @Nullable BLibPath searchAlongWayRound(
        UnifiedTerrainEvaluator climber,
        BlockPos startPos,
        BlockPos targetPos,
        java.util.Set<Long> strip
    ) {
        BLibPath path;
        wayRoundLimit = strip;

        try {
            path = searchSurfacePass(climber, startPos, targetPos);
        } finally {
            wayRoundLimit = null;
        }

        if (path == null || !path.isReached() || path.getNodes().isEmpty()) {
            return null;
        }

        // A route cut for length has lost its start (it is built back from its end): not one to follow.
        var first = path.getNodes().getFirst();

        return Math.abs(first.getX() - startPos.getX()) <= 2
            && Math.abs(first.getY() - startPos.getY()) <= 3
            && Math.abs(first.getZ() - startPos.getZ()) <= 2
                ? path
                : null;
    }

    /** {@return the next route along the way round this chase already found, or null when there is none to use} */
    private @Nullable BLibPath followRememberedWayRound(UnifiedTerrainEvaluator climber, BlockPos startPos, BlockPos targetPos) {
        var strip = wayRound;

        if (strip == null) {
            return null;
        }

        if (!within(wayRoundGoal, targetPos, WAY_ROUND_GOAL_RADIUS) || --wayRoundUsesLeft <= 0) {
            wayRound = null;
            return null;
        }

        var path = searchAlongWayRound(climber, startPos, targetPos, strip);

        if (path == null) {
            wayRound = null;
            return null;
        }

        climbLog("search to " + targetPos.toShortString() + ": along the way round found earlier - " + describe(path));

        return path;
    }

    /**
     * Nodes this path finder has closed over its lifetime, for {@code /blib perf}. Only ever read as a before/after
     * difference around one search, which {@code quiesce} keeps to one at a time per finder.
     */
    private long visitedNodesTotal;

    public @Nullable PathSearchSnapshot getLastSearchSnapshot() {
        return lastSearchSnapshot;
    }

    public long consumeFeatureUsageMask() {
        var mask = lastFeatureUsageMask;
        lastFeatureUsageMask = 0L;

        return mask;
    }

    public @Nullable BLibPath findPath(LevelReader level, BlockPos startPos, BlockPos targetPos) {
        quiesce();
        readSearchRules(level);
        debugEnabled = debugCaptureEnabled;

        var phaseStart = BLibPerfProfiler.pathPhasesWanted() ? System.nanoTime() : 0L;
        evaluator.prepare(level);
        applyFeatures();
        applyExcludedTerrains();
        recordPhase(BLibPerfProfiler.PATH_PHASE_PREPARE, phaseStart);

        try {
            Set<Long> corridor = null;
            var mode = PathSearchMode.DIRECT;

            if (shouldUseCorridor(startPos, targetPos)) {
                var corridorStart = BLibPerfProfiler.pathPhasesWanted() ? System.nanoTime() : 0L;
                var result = corridorFinder.findCorridor(level, startPos, targetPos);
                recordPhase(BLibPerfProfiler.PATH_PHASE_CORRIDOR, corridorStart);

                if (result != null) {
                    corridor = result.corridor();
                    mode = PathSearchMode.CORRIDOR;
                } else {
                    mode = PathSearchMode.DIRECT_FALLBACK;
                }
            }

            // Nov 10 - a full swimmer with a clear straight line through the water needs no search at all.
            var directSwim = tryDirectSwim(startPos, targetPos);

            if (directSwim != null) {
                noteSearchOutcome(targetPos, directSwim);
                return directSwim;
            }

            var climber = activeSurfaceEvaluator();

            if (climber == null) {
                return searchBlocks(startPos, targetPos, corridor, mode);
            }

            var path = searchWithClimbing(climber, startPos, targetPos, corridor, mode, null);
            noteSearchOutcome(targetPos, path);

            return path;
        } finally {
            var cleanupStart = BLibPerfProfiler.pathPhasesWanted() ? System.nanoTime() : 0L;
            evaluator.cleanup();
            releaseEvaluatorChunks();
            recordPhase(BLibPerfProfiler.PATH_PHASE_CLEANUP, cleanupStart);
        }
    }

    /** /blib perf: one of the extra (non-enum) path phases; a no-op when start is 0. */
    private static void recordPhase(int phase, long start) {
        if (start != 0L) {
            BLibPerfProfiler.recordPathPhase(phase, System.nanoTime() - start);
        }
    }

    /**
     * Asynchronous path finding. Snapshots chunk data and pre-populates the terrain cache on the calling thread, then
     * dispatches the A* search to a background thread. The evaluator must be a {@link UnifiedTerrainEvaluator}.
     *
     * @return a future that completes with the path (or null if no path found)
     */
    public CompletableFuture<@Nullable BLibPath> findPathAsync(LevelReader level, BlockPos startPos, BlockPos targetPos) {
        quiesce();
        readSearchRules(level);

        if (
            !features.asyncPathfinding()
                || features.blockBreaking()
                || !(evaluator instanceof UnifiedTerrainEvaluator unifiedEvaluator)
        ) {
            return CompletableFuture.completedFuture(findPath(level, startPos, targetPos));
        }

        debugEnabled = debugCaptureEnabled;

        // --- Main thread: snapshot chunks and pre-populate terrain cache ---

        var minCX = Math.min(startPos.getX(), targetPos.getX()) >> 4;
        var minCZ = Math.min(startPos.getZ(), targetPos.getZ()) >> 4;
        var maxCX = Math.max(startPos.getX(), targetPos.getX()) >> 4;
        var maxCZ = Math.max(startPos.getZ(), targetPos.getZ()) >> 4;

        unifiedEvaluator.prepareAsync();
        applyFeatures();
        applyExcludedTerrains();

        var asyncChunkMargin = tuning.asyncChunkMargin();

        // \u2b50\u2b50\u2b50 REFUSE A SEARCH WHOSE PRELOAD BOX IS ABSURD, RATHER THAN FREEZING THE SERVER IN IT.
        //
        // \u26a0\u26a0 THE LOOP BELOW CALLS A BLOCKING, GENERATE-IF-ABSENT getChunk ONCE PER CHUNK. The box is sized
        // purely by how far apart start and target are, so it grows with the SQUARE of the distance - a target a few
        // thousand blocks away means tens of thousands of chunks, every missing one generated synchronously on the
        // server thread. Live captures show it parked here for over FORTY SECONDS in a single tick.
        //
        // \u26a0 C2ME sharpens this rather than causing it: it reroutes chunk work through its own scheduler, so
        // blocking the main thread inside that scheduler stalls a system designed to be asynchronous. The same box
        // that merely stutters on vanilla becomes a multi-second freeze there.
        //
        // \u26a0 NO PATH, NOT A PARTIAL ONE. A truncated path toward something thousands of blocks away is an actor
        // walking hopefully in a direction forever. Every caller already handles NO_PATH; honest failure is what
        // lets them do something sensible instead.
        var boxWidth = (long) (maxCX - minCX + 1 + asyncChunkMargin * 2);
        var boxDepth = (long) (maxCZ - minCZ + 1 + asyncChunkMargin * 2);
        if (boxWidth * boxDepth > tuning.maxPreloadChunks()) {
            return CompletableFuture.completedFuture(null);
        }

        for (int cx = minCX - asyncChunkMargin; cx <= maxCX + asyncChunkMargin; cx++) {
            for (int cz = minCZ - asyncChunkMargin; cz <= maxCZ + asyncChunkMargin; cz++) {
                // ⚠ Oct 23 - NOT BLOCKING ANY MORE. Only chunks that are already loaded are snapshotted; a chunk that
                // is not is simply left out, and the background search reads it as empty air - no floor, nothing to
                // stand on, so it is not walkable. The old blocking getChunk loaded or GENERATED every missing chunk
                // in the box on the server thread before the search could even start (see
                // BlockAccessor.loadedChunkOrNull for why that froze C2ME packs).
                var chunk = com.blib.api.common.pathfinding.v1.evaluator.BlockAccessor.loadedChunkOrNull(level, cx, cz);
                if (chunk != null) {
                    unifiedEvaluator.preloadChunk(cx, cz, chunk);
                }
            }
        }

        if (shouldUseCorridor(startPos, targetPos)) {
            var margin = asyncChunkMargin * 16;
            classificationCache.prePopulateArea(
                level,
                Math.min(startPos.getX(), targetPos.getX()) - margin,
                Math.min(startPos.getY(), targetPos.getY()) - 16,
                Math.min(startPos.getZ(), targetPos.getZ()) - margin,
                Math.max(startPos.getX(), targetPos.getX()) + margin,
                Math.max(startPos.getY(), targetPos.getY()) + 16,
                Math.max(startPos.getZ(), targetPos.getZ()) + margin
            );
        }

        // --- Main thread: reachability check + corridor ---

        Set<Long> corridor = null;
        var mode = PathSearchMode.DIRECT;

        if (shouldUseCorridor(startPos, targetPos)) {
            var result = corridorFinder.findCorridor(level, startPos, targetPos);

            if (result != null) {
                corridor = result.corridor();
                mode = PathSearchMode.CORRIDOR;
            } else {
                mode = PathSearchMode.DIRECT_FALLBACK;
            }
        }

        // --- Background thread: run the search ---

        var capturedCorridor = corridor;
        var capturedMode = mode;
        var capturedClimber = activeSurfaceEvaluator();

        var ticket = new SearchTicket();
        var dispatchedGeneration = searchGeneration;
        inFlightSearch = ticket;

        return CompletableFuture.supplyAsync(() -> {
            // Abandoned while still queued: never touch the shared state. The CancellationException is what the
            // navigator already treats as "superseded", exactly as for a future cancelled before it ran.
            if (!ticket.tryStart()) {
                throw new CancellationException("Path search superseded before it started");
            }

            RUNNING_TICKET.set(ticket);

            try {
                BLibPath path = tryDirectSwim(startPos, targetPos);

                if (path != null) {
                    noteSearchOutcome(targetPos, path);
                } else if (capturedClimber == null) {
                    path = searchBlocks(startPos, targetPos, capturedCorridor, capturedMode);
                } else {
                    // Nov 9 - same two passes as findPath, on the same chunk snapshot.
                    path = searchWithClimbing(capturedClimber, startPos, targetPos, capturedCorridor, capturedMode, ticket);
                    noteSearchOutcome(targetPos, path);
                }

                if (ticket.shouldStop()) {
                    throw new CancellationException("Path search superseded");
                }

                return path;
            } finally {
                RUNNING_TICKET.remove();
                unifiedEvaluator.cleanup();

                // ⚠ ORDER MATTERS: release BEFORE finish(). A new search waits on finish(), so once it proceeds the
                // release is already complete and can never clear the snapshot it is filling.
                if (dispatchedGeneration == searchGeneration) {
                    unifiedEvaluator.releaseChunks();
                }

                ticket.finish();
            }
        }, PATHFINDING_EXECUTOR);
    }

    /**
     * Computes the section-level corridor without running a block-level search. Returns null if no corridor finder is
     * configured or if the target is unreachable. The evaluator is prepared and cleaned up within this call so that
     * terrain cost queries return correct values during the corridor search.
     */
    public @Nullable CorridorResult computeCorridor(LevelReader level, BlockPos startPos, BlockPos targetPos) {
        if (!features.sectionCorridor() || corridorFinder == null) {
            return null;
        }

        quiesce();
        evaluator.prepare(level);
        applyFeatures();
        applyExcludedTerrains();

        try {
            return corridorFinder.findCorridor(level, startPos, targetPos);
        } finally {
            evaluator.cleanup();
            releaseEvaluatorChunks();
        }
    }

    /**
     * Runs block-level A* directly without a section corridor gate. Use this as a fallback when the section-level route
     * is unavailable or when nearby targets need exact block-level digging/clearance decisions.
     */
    public @Nullable BLibPath findPathDirect(LevelReader level, BlockPos startPos, BlockPos targetPos) {
        quiesce();
        readSearchRules(level);
        debugEnabled = debugCaptureEnabled;

        evaluator.prepare(level);
        applyFeatures();
        applyExcludedTerrains();

        try {
            return searchSegment(startPos, targetPos, null, PathSearchMode.DIRECT);
        } finally {
            evaluator.cleanup();
            releaseEvaluatorChunks();
        }
    }

    /**
     * 🚨 Nov 10 - ONE SEARCH FOR EVERY ENTRY POINT. The segmented planner's searches (this class's findPathDirect and
     * findPathInCorridor) went straight to {@link #searchBlocks} - walking only. They are what EVERY synchronous search
     * runs through: the navigator's re-plan when a chased target moves, a stuck re-plan, and every search that may
     * break blocks (a xenomorph chase asks for block breaking, so all of its searches). So a xenomorph climbed only
     * when its very first route happened to come from the async path; the next re-plan replaced the climb with a walk
     * around the foot of the building, or with a fall from the wall it was already on. Now they search exactly as
     * {@link #findPath} does: the straight swim, then the climbing pass when climbing is allowed, else the walk.
     */
    private @Nullable BLibPath searchSegment(
        BlockPos startPos,
        BlockPos targetPos,
        @Nullable Set<Long> corridor,
        PathSearchMode mode
    ) {
        var directSwim = tryDirectSwim(startPos, targetPos);

        if (directSwim != null) {
            noteSearchOutcome(targetPos, directSwim);
            return directSwim;
        }

        var climber = activeSurfaceEvaluator();

        if (climber == null) {
            return searchBlocks(startPos, targetPos, corridor, mode);
        }

        var path = searchWithClimbing(climber, startPos, targetPos, corridor, mode, null);
        noteSearchOutcome(targetPos, path);

        return path;
    }

    /**
     * Runs a block-level A* search using a pre-computed corridor constraint. Use this with corridors obtained from
     * {@link #computeCorridor} for segmented long-distance pathfinding.
     */
    public @Nullable BLibPath findPathInCorridor(
        LevelReader level,
        BlockPos startPos,
        BlockPos targetPos,
        @Nullable Set<Long> corridor
    ) {
        quiesce();
        readSearchRules(level);
        debugEnabled = debugCaptureEnabled;

        evaluator.prepare(level);
        applyFeatures();
        applyExcludedTerrains();

        try {
            var activeCorridor = features.sectionCorridor() ? corridor : null;

            return searchSegment(
                startPos,
                targetPos,
                activeCorridor,
                activeCorridor != null ? PathSearchMode.CORRIDOR : PathSearchMode.DIRECT
            );
        } finally {
            evaluator.cleanup();
            releaseEvaluatorChunks();
        }
    }

    private void applyExcludedTerrains() {
        if (excludedTerrains != null && !excludedTerrains.isEmpty() && evaluator instanceof UnifiedTerrainEvaluator unified) {
            unified.excludeTerrains(excludedTerrains);
        }

        // Nov 10 - and the cells this mob could not get into (every search entry point comes through here).
        if (evaluator instanceof UnifiedTerrainEvaluator unified) {
            unified.setAvoidedCells(avoidedCells);
        }
    }

    private long @Nullable [] avoidedCells;

    /**
     * Nov 10 - cells to leave out of this path finder's searches, as {@code BlockPos.asLong} keys sorted ascending, or
     * null for none. See {@link UnifiedTerrainEvaluator#setAvoidedCells}.
     *
     * @param cells the cells, or null
     */
    public void setAvoidedCells(long @Nullable [] cells) {
        this.avoidedCells = cells;
    }

    private void applyFeatures() {
        if (evaluator instanceof UnifiedTerrainEvaluator unified) {
            unified.setFeatures(features);
        }
    }

    private boolean shouldUseCorridor(BlockPos startPos, BlockPos targetPos) {
        return features.sectionCorridor()
            && corridorFinder != null
            && startPos.distManhattan(targetPos) > tuning.corridorDistanceThreshold();
    }

    /**
     * Makes sure no earlier background search is still running on this pathfinder before its shared state is touched.
     * Called at the top of every search entry point and every setter a running search reads. Main thread only.
     */
    private void quiesce() {
        searchGeneration++;

        var previous = inFlightSearch;

        if (previous == null) {
            return;
        }

        inFlightSearch = null;

        if (!previous.abandonAndAwait(ABANDON_WAIT_MILLIS) && !warnedSlowAbandon) {
            warnedSlowAbandon = true;
            LOGGER.warn(
                "[BLib] A superseded path search was still running after {} ms; continuing without waiting (the pre-Sep-28 behaviour). Logged once.",
                ABANDON_WAIT_MILLIS
            );
        }
    }

    /** Sync searches run on the calling thread, and quiesce() already guaranteed nothing else is reading. */
    /*
     * ⭐ Oct 6 - FAILED-SEARCH CAP. /blib perf showed one warrior at 3 ms a tick: it kept re-searching a target it could
     * not reach, and a failed search always runs to the full node limit - the most expensive search there is. Now a
     * search to (within two blocks of) the goal this pathfinder just FAILED to reach gets half the node budget, then a
     * quarter, then an eighth (never under MIN_CAPPED_NODES), with one full-budget search every FULL_RETRY_EVERY tries
     * in case a long way round has opened. Reaching the goal, or asking for a different one, resets it. A capped search
     * still returns its best partial path, so the mob keeps closing in. Off: /gamerule blibPathFailedSearchCap false.
     */
    private static final int MIN_CAPPED_NODES = 128;

    private static final int MAX_FAILED_HALVINGS = 3;

    private static final int FULL_RETRY_EVERY = 6;

    private int activeNodeLimit = Integer.MAX_VALUE;

    private boolean failedSearchCapEnabled = true;

    private long failedGoal = Long.MIN_VALUE;

    private int failedRepeats;

    /** Reads this pathfinder's game rules from the level a search is about to run in (main thread). */
    private void readSearchRules(LevelReader level) {
        if (level instanceof net.minecraft.world.level.Level live && !live.isClientSide()) {
            failedSearchCapEnabled = live.getGameRules()
                .getBoolean(
                    com.blib.mod.common.registry.init.BLibGameRules.PATH_FAILED_SEARCH_CAP
                );
        }
    }

    private int nodeLimitFor(BlockPos targetPos, SearchConfig searchConfig) {
        var full = searchConfig.maxSearchNodes();

        if (!failedSearchCapEnabled || failedRepeats <= 0 || !nearFailedGoal(targetPos)) {
            return full;
        }

        // Every FULL_RETRY_EVERY-th repeat gets the whole budget again: a capped search cannot find a long detour,
        // and the target may have become reachable the long way round since.
        if (failedRepeats % FULL_RETRY_EVERY == 0) {
            return full;
        }

        var capped = Math.min(full, Math.max(MIN_CAPPED_NODES, full >> Math.min(failedRepeats, MAX_FAILED_HALVINGS)));

        if (capped < full) {
            BLibPerfProfiler.recordFailedSearchCap();
        }

        return capped;
    }

    private boolean nearFailedGoal(BlockPos targetPos) {
        if (failedGoal == Long.MIN_VALUE) {
            return false;
        }

        return Math.abs(BlockPos.getX(failedGoal) - targetPos.getX()) <= 2
            && Math.abs(BlockPos.getY(failedGoal) - targetPos.getY()) <= 2
            && Math.abs(BlockPos.getZ(failedGoal) - targetPos.getZ()) <= 2;
    }

    private void noteSearchOutcome(BlockPos targetPos, @Nullable BLibPath path) {
        if (path != null && path.isReached()) {
            failedRepeats = 0;
            failedGoal = Long.MIN_VALUE;
            return;
        }

        if (nearFailedGoal(targetPos)) {
            failedRepeats = failedRepeats >= 1_000_000 ? 1 : failedRepeats + 1;
        } else {
            failedGoal = targetPos.asLong();
            failedRepeats = 1;
        }
    }

    private void releaseEvaluatorChunks() {
        if (evaluator instanceof UnifiedTerrainEvaluator unified) {
            unified.releaseChunks();
        }
    }

    private @Nullable BLibPath searchBlocks(
        BlockPos startPos,
        BlockPos targetPos,
        @Nullable Set<Long> corridor,
        PathSearchMode mode
    ) {
        return searchBlocks(startPos, targetPos, corridor, mode, true);
    }

    /**
     * One block-level search.
     *
     * @param noteOutcome false when the caller will record the outcome itself - the two-pass climbing search does, so a
     *                    failed ordinary pass followed by a successful climb never counts as a failure, and the failed-
     *                    search budget cap never shrinks the climbing pass just because the ordinary pass before it
     *                    failed
     */
    private @Nullable BLibPath searchBlocks(
        BlockPos startPos,
        BlockPos targetPos,
        @Nullable Set<Long> corridor,
        PathSearchMode mode,
        boolean noteOutcome
    ) {
        // Oct 5 - /blib perf. Every block-level search, blocking or background, goes through here.
        if (!BLibPerfProfiler.isActive()) {
            var unprofiled = searchBlocksUnprofiled(startPos, targetPos, corridor, mode);

            if (noteOutcome) {
                noteSearchOutcome(targetPos, unprofiled);
            }

            return unprofiled;
        }

        var startNanos = System.nanoTime();
        var visitedBefore = visitedNodesTotal;
        var path = searchBlocksUnprofiled(startPos, targetPos, corridor, mode);
        BLibPerfProfiler.recordBlibPathSearch(
            System.nanoTime() - startNanos,
            (int) (visitedNodesTotal - visitedBefore),
            path == null,
            path != null && !path.isReached()
        );

        if (noteOutcome) {
            noteSearchOutcome(targetPos, path);
        }

        return path;
    }

    private @Nullable BLibPath searchBlocksUnprofiled(
        BlockPos startPos,
        BlockPos targetPos,
        @Nullable Set<Long> corridor,
        PathSearchMode mode
    ) {
        lastFeatureUsageMask = 0L;
        var recorder = debugEnabled ? new PathSearchDebugRecorder() : null;
        var searchConfig = config;
        var activeTuning = tuning;
        setEvaluatorDebugRecorder(recorder);

        try {
            if (corridor != null) {
                markFeatureUsed(recorder, PathfindingFeature.SECTION_CORRIDOR);
            }

            var path = searchBlocksWithDiagnostics(startPos, targetPos, corridor, mode, recorder, searchConfig, activeTuning);
            lastFeatureUsageMask = recorder != null ? recorder.featureUsageMask() : 0L;

            return path;
        } finally {
            setEvaluatorDebugRecorder(null);
        }
    }

    private void setEvaluatorDebugRecorder(@Nullable PathSearchDebugRecorder recorder) {
        if (evaluator instanceof UnifiedTerrainEvaluator unified) {
            unified.setDebugRecorder(recorder);
        }
    }

    private @Nullable BLibPath searchBlocksWithDiagnostics(
        BlockPos startPos,
        BlockPos targetPos,
        @Nullable Set<Long> corridor,
        PathSearchMode mode,
        @Nullable PathSearchDebugRecorder recorder,
        SearchConfig searchConfig,
        PathfindingTuning activeTuning
    ) {
        activeNodeLimit = nodeLimitFor(targetPos, searchConfig);
        var totalStart = startTiming(recorder);
        var nodeResolutionStart = startTiming(recorder);
        var startNode = evaluator.getStartNode(startPos);
        var resolvedStartPos = new BlockPos(startNode.getX(), startNode.getY(), startNode.getZ());
        var goalNode = evaluator.getGoalNode(resolvedStartPos, targetPos);
        recordTiming(recorder, PathSearchTimingPhase.NODE_RESOLUTION, nodeResolutionStart);

        if (shouldUseBidirectionalSearch()) {
            markFeatureUsed(recorder, PathfindingFeature.BIDIRECTIONAL_SEARCH);
            return searchBlocksBidirectionalWithDiagnostics(
                startPos,
                targetPos,
                corridor,
                bidirectionalMode(mode),
                recorder,
                searchConfig,
                activeTuning,
                startNode,
                goalNode,
                totalStart
            );
        }

        var setupStart = startTiming(recorder);
        startNode.setGCost(0);
        startNode.setHCost(heuristic(startNode, goalNode, searchConfig));

        openSet.clear();
        closedNodes.clear();
        openSet.add(startNode);
        recordTiming(recorder, PathSearchTimingPhase.SEARCH_SETUP, setupStart);

        var visitedCount = 0;
        PathNode bestNode = startNode;
        var stopTicket = RUNNING_TICKET.get();

        while (!openSet.isEmpty() && visitedCount < activeNodeLimit) {
            // Sep 28 - a superseded background search leaves at once instead of running to its node limit.
            if (stopTicket != null && stopTicket.shouldStop()) {
                return null;
            }

            var pollStart = startTiming(recorder);
            var current = openSet.poll();
            recordTiming(recorder, PathSearchTimingPhase.OPEN_SET_POLL, pollStart);

            var closedRecordStart = startTiming(recorder);
            if (current.isClosed()) {
                reject(recorder, PathRejectionReason.ALREADY_CLOSED, current);
                recordTiming(recorder, PathSearchTimingPhase.CLOSED_NODE_RECORD, closedRecordStart);
                continue;
            }

            current.setClosed(true);
            if (recorder != null) {
                recorder.recordClosedNode(current, false);
            }

            if (debugEnabled) {
                closedNodes.add(current);
            }

            visitedCount++;
            visitedNodesTotal++;
            recordTiming(recorder, PathSearchTimingPhase.CLOSED_NODE_RECORD, closedRecordStart);

            var goalTestStart = startTiming(recorder);
            if (current.equals(goalNode)) {
                recordTiming(recorder, PathSearchTimingPhase.GOAL_TEST, goalTestStart);
                var pathBuildStart = startTiming(recorder);
                var path = buildPath(current, true, searchConfig);
                recordTiming(recorder, PathSearchTimingPhase.PATH_BUILD, pathBuildStart);
                recordTiming(recorder, PathSearchTimingPhase.TOTAL_SEARCH, totalStart);
                lastSearchSnapshot = debugEnabled
                    ? buildSnapshot(
                        closedNodes,
                        path,
                        corridor,
                        visitedCount,
                        startPos,
                        targetPos,
                        startNode,
                        goalNode,
                        current,
                        mode,
                        PathSearchTermination.GOAL_REACHED,
                        recorder,
                        searchConfig
                    )
                    : null;

                return path;
            }
            recordTiming(recorder, PathSearchTimingPhase.GOAL_TEST, goalTestStart);

            var bestNodeUpdateStart = startTiming(recorder);
            if (current.distanceSquaredTo(goalNode) < bestNode.distanceSquaredTo(goalNode)) {
                bestNode = current;
            }
            recordTiming(recorder, PathSearchTimingPhase.BEST_NODE_UPDATE, bestNodeUpdateStart);

            var neighborGenerationStart = startTiming(recorder);
            var neighborCount = getNeighbors(current, neighborBuffer);
            recordTiming(recorder, PathSearchTimingPhase.NEIGHBOR_GENERATION, neighborGenerationStart);

            for (int i = 0; i < neighborCount; i++) {
                var neighbor = neighborBuffer[i];

                var filterStart = startTiming(recorder);
                if (neighbor.isClosed()) {
                    reject(recorder, PathRejectionReason.ALREADY_CLOSED, neighbor);
                    rejectEdge(recorder, current, neighbor, PathRejectionReason.ALREADY_CLOSED, false);
                    recordTiming(recorder, PathSearchTimingPhase.NEIGHBOR_FILTERING, filterStart);
                    continue;
                }

                if (corridor != null && !SectionCorridorFinder.isInCorridor(neighbor, corridor)) {
                    reject(recorder, PathRejectionReason.OUTSIDE_CORRIDOR, neighbor);
                    rejectEdge(recorder, current, neighbor, PathRejectionReason.OUTSIDE_CORRIDOR, false);
                    recordTiming(recorder, PathSearchTimingPhase.NEIGHBOR_FILTERING, filterStart);
                    continue;
                }

                // Nov 12 - a search held to a way round found from the far end (see searchBackFromTarget).
                var along = wayRoundLimit;

                if (along != null && !along.contains(BlockPos.asLong(neighbor.getX(), neighbor.getY(), neighbor.getZ()))) {
                    recordTiming(recorder, PathSearchTimingPhase.NEIGHBOR_FILTERING, filterStart);
                    continue;
                }
                recordTiming(recorder, PathSearchTimingPhase.NEIGHBOR_FILTERING, filterStart);

                var edgeCostStart = startTiming(recorder);
                var edgeCost = current.distanceTo(neighbor) * evaluator.getTerrainCost(neighbor.getTerrainType())
                    + neighbor.getPendingCostMalus();

                // Following the route we are already on is cheaper than an equally good alternative. This is
                // what stops a chasing mob flip-flopping between two near-equal ways round an obstacle every
                // time its moving target nudges the search. Clamped below 1 in PathfindingTuning, so the edge
                // is always discounted and never free or negative.
                if (
                    !preferredCorridor.isEmpty()
                        && preferredCorridor.contains(BlockPos.asLong(neighbor.getX(), neighbor.getY(), neighbor.getZ()))
                ) {
                    edgeCost *= 1.0f - activeTuning.replanCorridorBias();
                }
                var tentativeG = current.getGCost() + edgeCost;
                recordTiming(recorder, PathSearchTimingPhase.EDGE_COSTING, edgeCostStart);

                var improvementFilterStart = startTiming(recorder);
                if (neighbor.getGCost() > 0 && tentativeG >= neighbor.getGCost() - activeTuning.minImprovement()) {
                    reject(recorder, PathRejectionReason.NOT_BETTER, neighbor);
                    rejectEdge(recorder, current, neighbor, PathRejectionReason.NOT_BETTER, false);
                    recordTiming(recorder, PathSearchTimingPhase.NEIGHBOR_FILTERING, improvementFilterStart);
                    continue;
                }
                recordTiming(recorder, PathSearchTimingPhase.NEIGHBOR_FILTERING, improvementFilterStart);

                var queueUpdateStart = startTiming(recorder);
                neighbor.setParent(current);
                neighbor.commitPendingTraversal();
                neighbor.setGCost(tentativeG);
                neighbor.setHCost(heuristic(neighbor, goalNode, searchConfig));
                openSet.add(neighbor);
                recordOpenNode(recorder, neighbor, current, tentativeG, neighbor.getHCost(), false);
                recordTiming(recorder, PathSearchTimingPhase.QUEUE_UPDATE, queueUpdateStart);
            }
        }

        BLibPath path = null;

        if (features.partialPathResults() && bestNode != startNode) {
            markFeatureUsed(recorder, PathfindingFeature.PARTIAL_PATH_RESULTS);
            var pathBuildStart = startTiming(recorder);
            path = buildPath(bestNode, false, searchConfig);
            recordTiming(recorder, PathSearchTimingPhase.PATH_BUILD, pathBuildStart);
        }

        var termination = visitedCount >= activeNodeLimit
            ? PathSearchTermination.BUDGET_EXHAUSTED
            : PathSearchTermination.OPEN_SET_EXHAUSTED;
        if (path == null && bestNode == startNode) {
            termination = PathSearchTermination.START_ONLY;
        }

        recordTiming(recorder, PathSearchTimingPhase.TOTAL_SEARCH, totalStart);
        lastSearchSnapshot = debugEnabled
            ? buildSnapshot(
                closedNodes,
                path,
                corridor,
                visitedCount,
                startPos,
                targetPos,
                startNode,
                goalNode,
                bestNode,
                mode,
                termination,
                recorder,
                searchConfig
            )
            : null;

        return path;
    }

    private boolean shouldUseBidirectionalSearch() {
        return features.bidirectionalSearch() && evaluator.supportsBidirectionalSearch();
    }

    private boolean shouldExpandForwardBidirectional(
        PriorityQueue<SearchRecord> forwardOpenSet,
        PriorityQueue<SearchRecord> backwardOpenSet,
        int visitedCount
    ) {
        if (forwardOpenSet.isEmpty()) {
            return false;
        }

        if (backwardOpenSet.isEmpty()) {
            return true;
        }

        if (features.balancedBidirectionalExpansion()) {
            return (visitedCount & 1) == 0;
        }

        return forwardOpenSet.peek().totalCost() <= backwardOpenSet.peek().totalCost();
    }

    private PathSearchMode bidirectionalMode(PathSearchMode mode) {
        return switch (mode) {
            case CORRIDOR -> PathSearchMode.BIDIRECTIONAL_CORRIDOR;
            case DIRECT_FALLBACK -> PathSearchMode.BIDIRECTIONAL_DIRECT_FALLBACK;
            case DIRECT -> PathSearchMode.BIDIRECTIONAL_DIRECT;
            case BIDIRECTIONAL_DIRECT, BIDIRECTIONAL_CORRIDOR, BIDIRECTIONAL_DIRECT_FALLBACK -> mode;
        };
    }

    private @Nullable BLibPath searchBlocksBidirectionalWithDiagnostics(
        BlockPos startPos,
        BlockPos targetPos,
        @Nullable Set<Long> corridor,
        PathSearchMode mode,
        @Nullable PathSearchDebugRecorder recorder,
        SearchConfig searchConfig,
        PathfindingTuning activeTuning,
        PathNode startNode,
        PathNode goalNode,
        long totalStart
    ) {
        var setupStart = startTiming(recorder);
        var forwardOpenSet = new PriorityQueue<SearchRecord>();
        var backwardOpenSet = new PriorityQueue<SearchRecord>();
        var forwardRecords = new HashMap<PathNode, SearchRecord>();
        var backwardRecords = new HashMap<PathNode, SearchRecord>();
        var forwardClosed = new HashSet<PathNode>();
        var backwardClosed = new HashSet<PathNode>();

        closedNodes.clear();

        var startRecord = new SearchRecord(startNode, null, 0.0f, heuristic(startNode, goalNode, searchConfig));
        var goalRecord = new SearchRecord(goalNode, null, 0.0f, heuristic(goalNode, startNode, searchConfig));

        forwardRecords.put(startNode, startRecord);
        backwardRecords.put(goalNode, goalRecord);
        forwardOpenSet.add(startRecord);
        backwardOpenSet.add(goalRecord);
        recordTiming(recorder, PathSearchTimingPhase.SEARCH_SETUP, setupStart);

        if (startNode.equals(goalNode)) {
            var materializeStart = startTiming(recorder);
            var nodes = materializePath(List.of(startNode), true, goalNode, searchConfig, recorder);
            recordTiming(recorder, PathSearchTimingPhase.PATH_MATERIALIZATION, materializeStart);
            var path = nodes != null ? new BLibPath(nodes, true) : null;
            recordTiming(recorder, PathSearchTimingPhase.TOTAL_SEARCH, totalStart);
            lastSearchSnapshot = debugEnabled
                ? buildSnapshot(
                    closedNodes,
                    path,
                    corridor,
                    0,
                    startPos,
                    targetPos,
                    startNode,
                    goalNode,
                    startNode,
                    mode,
                    PathSearchTermination.GOAL_REACHED,
                    recorder,
                    searchConfig
                )
                : null;

            return path;
        }

        if (features.balancedBidirectionalExpansion()) {
            markFeatureUsed(recorder, PathfindingFeature.BALANCED_BIDIRECTIONAL_EXPANSION);
        }

        var visitedCount = 0;
        var bestForwardRecord = startRecord;
        BidirectionalMeet meet = null;
        var stopTicket = RUNNING_TICKET.get();

        while (
            !forwardOpenSet.isEmpty()
                && !backwardOpenSet.isEmpty()
                && visitedCount < activeNodeLimit
        ) {
            // Sep 28 - a superseded background search leaves at once instead of running to its node limit.
            if (stopTicket != null && stopTicket.shouldStop()) {
                return null;
            }

            var directionSelectStart = startTiming(recorder);
            var expandForward = shouldExpandForwardBidirectional(forwardOpenSet, backwardOpenSet, visitedCount);
            recordTiming(recorder, PathSearchTimingPhase.BIDIRECTIONAL_DIRECTION_SELECT, directionSelectStart);
            var expanded = expandForward
                ? expandBidirectionalSide(
                    forwardOpenSet,
                    forwardRecords,
                    backwardRecords,
                    forwardClosed,
                    corridor,
                    goalNode,
                    true,
                    recorder,
                    searchConfig,
                    activeTuning
                )
                : expandBidirectionalSide(
                    backwardOpenSet,
                    backwardRecords,
                    forwardRecords,
                    backwardClosed,
                    corridor,
                    startNode,
                    false,
                    recorder,
                    searchConfig,
                    activeTuning
                );

            if (expanded == null) {
                continue;
            }

            visitedCount++;
            visitedNodesTotal++;

            if (expanded.forwardRecord() != null) {
                bestForwardRecord = closerToGoal(expanded.forwardRecord(), bestForwardRecord, goalNode)
                    ? expanded.forwardRecord()
                    : bestForwardRecord;
            }

            if (expanded.meet() != null) {
                meet = expanded.meet();
                break;
            }
        }

        BLibPath path = null;
        var bestNode = bestForwardRecord.node();
        var termination = PathSearchTermination.OPEN_SET_EXHAUSTED;

        if (meet != null) {
            var pathBuildStart = startTiming(recorder);
            var nodes = reconstructBidirectionalNodes(meet.forwardRecord(), meet.backwardRecord(), searchConfig);
            recordTiming(recorder, PathSearchTimingPhase.PATH_BUILD, pathBuildStart);
            var materializeStart = startTiming(recorder);
            nodes = materializePath(nodes, true, goalNode, searchConfig, recorder);
            recordTiming(recorder, PathSearchTimingPhase.PATH_MATERIALIZATION, materializeStart);
            path = nodes != null ? new BLibPath(nodes, true) : null;
            bestNode = meet.forwardRecord().node();
            termination = PathSearchTermination.GOAL_REACHED;
        } else {
            if (visitedCount >= activeNodeLimit) {
                termination = PathSearchTermination.BUDGET_EXHAUSTED;
            } else if (bestForwardRecord == startRecord) {
                termination = PathSearchTermination.START_ONLY;
            }

            if (features.partialPathResults() && bestForwardRecord != startRecord) {
                markFeatureUsed(recorder, PathfindingFeature.PARTIAL_PATH_RESULTS);
                var pathBuildStart = startTiming(recorder);
                var nodes = reconstructForwardNodes(bestForwardRecord, searchConfig);
                recordTiming(recorder, PathSearchTimingPhase.PATH_BUILD, pathBuildStart);
                var materializeStart = startTiming(recorder);
                nodes = materializePath(nodes, false, goalNode, searchConfig, recorder);
                recordTiming(recorder, PathSearchTimingPhase.PATH_MATERIALIZATION, materializeStart);
                path = nodes != null ? new BLibPath(nodes, false) : null;
            }
        }

        recordTiming(recorder, PathSearchTimingPhase.TOTAL_SEARCH, totalStart);
        lastSearchSnapshot = debugEnabled
            ? buildSnapshot(
                closedNodes,
                path,
                corridor,
                visitedCount,
                startPos,
                targetPos,
                startNode,
                goalNode,
                bestNode,
                mode,
                termination,
                recorder,
                searchConfig
            )
            : null;

        return path;
    }

    private @Nullable BidirectionalExpansion expandBidirectionalSide(
        PriorityQueue<SearchRecord> openSet,
        HashMap<PathNode, SearchRecord> ownRecords,
        HashMap<PathNode, SearchRecord> otherRecords,
        HashSet<PathNode> ownClosed,
        @Nullable Set<Long> corridor,
        PathNode heuristicTarget,
        boolean forward,
        @Nullable PathSearchDebugRecorder recorder,
        SearchConfig searchConfig,
        PathfindingTuning activeTuning
    ) {
        while (!openSet.isEmpty()) {
            var pollStart = startTiming(recorder);
            var current = openSet.poll();
            recordTiming(recorder, PathSearchTimingPhase.OPEN_SET_POLL, pollStart);

            if (ownRecords.get(current.node()) != current) {
                continue;
            }

            var closedRecordStart = startTiming(recorder);
            if (!ownClosed.add(current.node())) {
                reject(recorder, PathRejectionReason.ALREADY_CLOSED, current.node());
                recordTiming(recorder, PathSearchTimingPhase.CLOSED_NODE_RECORD, closedRecordStart);
                continue;
            }

            if (recorder != null) {
                recorder.recordClosedNode(current.node(), !forward);
            }

            if (debugEnabled) {
                current.node().setGCost(current.gCost());
                current.node().setHCost(current.hCost());
                current.node().setClosed(true);
                closedNodes.add(current.node());
            }
            recordTiming(recorder, PathSearchTimingPhase.CLOSED_NODE_RECORD, closedRecordStart);

            var meetCheckStart = startTiming(recorder);
            var otherRecord = otherRecords.get(current.node());

            if (otherRecord != null) {
                recordTiming(recorder, PathSearchTimingPhase.BIDIRECTIONAL_MEET_CHECK, meetCheckStart);
                return new BidirectionalExpansion(
                    forward ? current : otherRecord,
                    new BidirectionalMeet(forward ? current : otherRecord, forward ? otherRecord : current)
                );
            }
            recordTiming(recorder, PathSearchTimingPhase.BIDIRECTIONAL_MEET_CHECK, meetCheckStart);

            var neighborGenerationStart = startTiming(recorder);
            var neighborCount = forward
                ? getNeighbors(current, neighborBuffer)
                : getPredecessors(current, neighborBuffer);
            recordTiming(recorder, PathSearchTimingPhase.NEIGHBOR_GENERATION, neighborGenerationStart);

            for (int i = 0; i < neighborCount; i++) {
                var neighbor = neighborBuffer[i];

                var filterStart = startTiming(recorder);
                if (ownClosed.contains(neighbor)) {
                    reject(recorder, PathRejectionReason.ALREADY_CLOSED, neighbor);
                    rejectEdge(recorder, current.node(), neighbor, PathRejectionReason.ALREADY_CLOSED, !forward);
                    recordTiming(recorder, PathSearchTimingPhase.NEIGHBOR_FILTERING, filterStart);
                    continue;
                }

                if (corridor != null && !SectionCorridorFinder.isInCorridor(neighbor, corridor)) {
                    reject(recorder, PathRejectionReason.OUTSIDE_CORRIDOR, neighbor);
                    rejectEdge(recorder, current.node(), neighbor, PathRejectionReason.OUTSIDE_CORRIDOR, !forward);
                    recordTiming(recorder, PathSearchTimingPhase.NEIGHBOR_FILTERING, filterStart);
                    continue;
                }
                recordTiming(recorder, PathSearchTimingPhase.NEIGHBOR_FILTERING, filterStart);

                var edgeCostStart = startTiming(recorder);
                var edgeCost = bidirectionalEdgeCost(current.node(), neighbor, forward);
                var tentativeG = current.gCost() + edgeCost;
                var existing = ownRecords.get(neighbor);
                recordTiming(recorder, PathSearchTimingPhase.EDGE_COSTING, edgeCostStart);

                var improvementFilterStart = startTiming(recorder);
                if (
                    existing != null
                        && tentativeG >= existing.gCost() - activeTuning.minImprovement()
                ) {
                    reject(recorder, PathRejectionReason.NOT_BETTER, neighbor);
                    rejectEdge(recorder, current.node(), neighbor, PathRejectionReason.NOT_BETTER, !forward);
                    recordTiming(recorder, PathSearchTimingPhase.NEIGHBOR_FILTERING, improvementFilterStart);
                    continue;
                }
                recordTiming(recorder, PathSearchTimingPhase.NEIGHBOR_FILTERING, improvementFilterStart);

                var queueUpdateStart = startTiming(recorder);
                var nextRecord = new SearchRecord(
                    neighbor,
                    current,
                    tentativeG,
                    heuristic(neighbor, heuristicTarget, searchConfig)
                );

                ownRecords.put(neighbor, nextRecord);
                openSet.add(nextRecord);
                recordOpenNode(recorder, neighbor, current.node(), tentativeG, nextRecord.hCost(), !forward);
                if (!forward && recorder != null) {
                    recorder.recordAcceptedEdge(current.node(), neighbor, edgeType(current.node(), neighbor), true);
                }
                recordTiming(recorder, PathSearchTimingPhase.QUEUE_UPDATE, queueUpdateStart);

                meetCheckStart = startTiming(recorder);
                otherRecord = otherRecords.get(neighbor);

                if (otherRecord != null) {
                    recordTiming(recorder, PathSearchTimingPhase.BIDIRECTIONAL_MEET_CHECK, meetCheckStart);
                    return new BidirectionalExpansion(
                        forward ? nextRecord : null,
                        new BidirectionalMeet(forward ? nextRecord : otherRecord, forward ? otherRecord : nextRecord)
                    );
                }
                recordTiming(recorder, PathSearchTimingPhase.BIDIRECTIONAL_MEET_CHECK, meetCheckStart);
            }

            return new BidirectionalExpansion(forward ? current : null, null);
        }

        return null;
    }

    private float bidirectionalEdgeCost(PathNode current, PathNode neighbor, boolean forward) {
        if (forward) {
            return current.distanceTo(neighbor) * evaluator.getTerrainCost(neighbor.getTerrainType())
                + neighbor.getPendingCostMalus();
        }

        return neighbor.distanceTo(current) * evaluator.getTerrainCost(current.getTerrainType())
            + current.getPendingCostMalus();
    }

    private boolean closerToGoal(SearchRecord candidate, SearchRecord currentBest, PathNode goalNode) {
        return candidate.node().distanceSquaredTo(goalNode) < currentBest.node().distanceSquaredTo(goalNode);
    }

    private List<PathNode> reconstructBidirectionalNodes(
        SearchRecord forwardMeet,
        SearchRecord backwardMeet,
        SearchConfig searchConfig
    ) {
        var nodes = reconstructForwardNodes(forwardMeet, searchConfig);
        var current = backwardMeet.parent();

        while (current != null && nodes.size() < searchConfig.maxPathLength()) {
            nodes.add(current.node());
            current = current.parent();
        }

        return nodes;
    }

    private List<PathNode> reconstructForwardNodes(SearchRecord endRecord, SearchConfig searchConfig) {
        var nodes = new ArrayList<PathNode>();
        var current = endRecord;

        while (current != null && nodes.size() < searchConfig.maxPathLength()) {
            nodes.add(current.node());
            current = current.parent();
        }

        Collections.reverse(nodes);

        return nodes;
    }

    private @Nullable List<PathNode> materializePath(
        List<PathNode> nodes,
        boolean reached,
        PathNode goalNode,
        SearchConfig searchConfig,
        @Nullable PathSearchDebugRecorder recorder
    ) {
        if (nodes.isEmpty()) {
            return null;
        }

        var materialized = new ArrayList<PathNode>(Math.min(nodes.size(), searchConfig.maxPathLength()));
        var start = nodes.getFirst();

        start.setParent(null);
        start.setGCost(0.0f);
        start.setHCost(heuristic(start, goalNode, searchConfig));
        materialized.add(start);

        var totalCost = 0.0f;

        for (var index = 1; index < nodes.size() && materialized.size() < searchConfig.maxPathLength(); index++) {
            var from = nodes.get(index - 1);
            var to = nodes.get(index);
            var neighborCount = evaluator.getNeighbors(from, neighborBuffer);
            var committed = false;

            for (var neighborIndex = 0; neighborIndex < neighborCount; neighborIndex++) {
                var neighbor = neighborBuffer[neighborIndex];

                if (!neighbor.equals(to)) {
                    continue;
                }

                totalCost += from.distanceTo(neighbor) * evaluator.getTerrainCost(neighbor.getTerrainType())
                    + neighbor.getPendingCostMalus();
                neighbor.setParent(from);
                neighbor.commitPendingTraversal();
                neighbor.setGCost(totalCost);
                neighbor.setHCost(heuristic(neighbor, goalNode, searchConfig));
                materialized.add(neighbor);
                committed = true;
                break;
            }

            if (!committed) {
                return reached ? null : materialized;
            }
        }

        return materialized;
    }

    private PathSearchSnapshot buildSnapshot(
        List<PathNode> closedNodes,
        @Nullable BLibPath path,
        @Nullable Set<Long> corridor,
        int visitedCount,
        BlockPos startPos,
        BlockPos targetPos,
        PathNode startNode,
        PathNode goalNode,
        PathNode bestNode,
        PathSearchMode mode,
        PathSearchTermination termination,
        @Nullable PathSearchDebugRecorder recorder,
        SearchConfig searchConfig
    ) {
        var snapshotStart = startTiming(recorder);
        var pathIndexByNode = new HashMap<PathNode, Integer>();

        if (path != null) {
            for (int i = 0; i < path.getNodeCount(); i++) {
                pathIndexByNode.put(path.getNode(i), i);
            }
        }

        var entries = new ArrayList<DebugNodeEntry>(closedNodes.size());
        var closedNodeSet = new HashSet<>(closedNodes);

        for (var i = 0; i < closedNodes.size(); i++) {
            var node = closedNodes.get(i);
            entries.add(toDebugEntry(node, pathIndexByNode.getOrDefault(node, -1), i));
        }

        if (path != null) {
            for (int i = 0; i < path.getNodeCount(); i++) {
                var node = path.getNode(i);

                if (!closedNodeSet.contains(node)) {
                    entries.add(toDebugEntry(node, i, -1));
                }
            }
        }

        var reached = path != null && path.isReached();
        recordTiming(recorder, PathSearchTimingPhase.SNAPSHOT_BUILD, snapshotStart);
        var diagnostics = new PathSearchDebugData(
            mode,
            path == null ? PathSearchOutcome.FAILED : reached ? PathSearchOutcome.COMPLETE : PathSearchOutcome.PARTIAL,
            termination,
            PathDebugBlockPos.of(startPos),
            PathDebugBlockPos.of(targetPos),
            new PathDebugBlockPos(goalNode.getX(), goalNode.getY(), goalNode.getZ()),
            new PathDebugBlockPos(bestNode.getX(), bestNode.getY(), bestNode.getZ()),
            visitedCount,
            searchConfig.maxSearchNodes(),
            path != null ? path.getNodeCount() : 0,
            reached,
            corridor != null,
            corridor != null ? corridor.size() : 0,
            recorder != null ? recorder.rejectionSummary() : List.of(),
            recorder != null ? recorder.timingSummary() : List.of()
        );

        return new PathSearchSnapshot(
            entries,
            collectStableGroundEntries(path),
            corridor != null ? List.copyOf(corridor) : List.<Long>of(),
            recorder != null ? recorder.openNodeEntries() : List.of(),
            recorder != null ? recorder.edgeAttemptEntries() : List.of(),
            recorder != null ? recorder.clearanceBoxEntries() : List.of(),
            recorder != null ? recorder.supportFootprintEntries() : List.of(),
            recorder != null ? recorder.blockingBlockEntries() : List.of(),
            visitedCount,
            searchConfig.maxSearchNodes(),
            diagnostics
        );
    }

    private static List<StableGroundDebugEntry> collectStableGroundEntries(@Nullable BLibPath path) {
        if (path == null) {
            return List.of();
        }

        var stableGround = new LinkedHashMap<PathDebugBlockPos, StableGroundDebugEntry>();

        for (int i = 0; i < path.getNodeCount(); i++) {
            var node = path.getNode(i);
            if (!node.hasStableGround()) {
                continue;
            }

            for (int dx = 0; dx < node.getStableGroundXSize(); dx++) {
                for (int dz = 0; dz < node.getStableGroundZSize(); dz++) {
                    var pos = new PathDebugBlockPos(
                        node.getStableGroundX() + dx,
                        node.getStableGroundY(),
                        node.getStableGroundZ() + dz
                    );
                    stableGround.putIfAbsent(pos, new StableGroundDebugEntry(pos.x(), pos.y(), pos.z(), i));
                }
            }
        }

        return List.copyOf(stableGround.values());
    }

    private static DebugNodeEntry toDebugEntry(PathNode node, int pathIndex, int expansionOrder) {
        var parent = node.getParent() != null
            ? new PathDebugBlockPos(node.getParent().getX(), node.getParent().getY(), node.getParent().getZ())
            : PathDebugBlockPos.NONE;
        return new DebugNodeEntry(
            node.getX(),
            node.getY(),
            node.getZ(),
            node.getTerrainType().ordinal(),
            pathIndex,
            node.getGCost(),
            node.getHCost(),
            node.getCostMalus(),
            expansionOrder,
            parent,
            blockBreakPlan(node)
        );
    }

    private static List<PathDebugBlockPos> blockBreakPlan(PathNode node) {
        if (!node.requiresBlockBreaking()) {
            return List.of();
        }

        var blocks = new ArrayList<PathDebugBlockPos>(node.getBlockBreakPlan().size());

        for (var block : node.getBlockBreakPlan().blocks()) {
            blocks.add(new PathDebugBlockPos(block.getX(), block.getY(), block.getZ()));
        }

        return List.copyOf(blocks);
    }

    private static void reject(@Nullable PathSearchDebugRecorder recorder, PathRejectionReason reason, PathNode node) {
        if (recorder != null) {
            recorder.reject(reason, node.getX(), node.getY(), node.getZ());
        }
    }

    private static long startTiming(@Nullable PathSearchDebugRecorder recorder) {
        if (recorder != null) {
            return recorder.startTiming();
        }

        // Oct 6 - with no debug recorder attached, the same timing points feed /blib perf's path-phase table while a
        // session runs on the server thread (one static read otherwise).
        return BLibPerfProfiler.pathPhasesWanted() ? System.nanoTime() : 0L;
    }

    private static void recordTiming(
        @Nullable PathSearchDebugRecorder recorder,
        PathSearchTimingPhase phase,
        long startNanos
    ) {
        if (recorder != null) {
            recorder.recordTiming(phase, startNanos);
        } else if (startNanos != 0L) {
            BLibPerfProfiler.recordPathPhase(phase.ordinal(), System.nanoTime() - startNanos);
        }
    }

    private static void rejectEdge(
        @Nullable PathSearchDebugRecorder recorder,
        PathNode from,
        PathNode to,
        PathRejectionReason reason,
        boolean backward
    ) {
        if (recorder != null) {
            recorder.recordRejectedEdge(from, to, edgeType(from, to), reason, backward);
        }
    }

    private static void recordOpenNode(
        @Nullable PathSearchDebugRecorder recorder,
        PathNode node,
        PathNode parent,
        float gCost,
        float hCost,
        boolean backward
    ) {
        if (recorder != null) {
            recorder.recordOpenNode(node, parent, gCost, hCost, backward);
        }
    }

    private static PathEdgeDebugType edgeType(PathNode from, PathNode to) {
        if (to.requiresBlockBreaking()) {
            return PathEdgeDebugType.BLOCK_BREAKING;
        }

        if (from.getTerrainType() == TerrainType.WATER || to.getTerrainType() == TerrainType.WATER) {
            return from.getY() == to.getY() ? PathEdgeDebugType.WATER_TRAVEL : PathEdgeDebugType.WATER_VERTICAL;
        }

        if (to.getY() > from.getY()) {
            return PathEdgeDebugType.STEP_UP;
        }

        if (to.getY() < from.getY()) {
            return PathEdgeDebugType.STEP_DOWN;
        }

        return PathEdgeDebugType.SAME_LEVEL;
    }

    private static void markFeatureUsed(@Nullable PathSearchDebugRecorder recorder, PathfindingFeature feature) {
        if (recorder != null) {
            recorder.markFeatureUsed(feature);
        }
    }

    private int getNeighbors(PathNode current, PathNode[] neighbors) {
        if (!features.parentEdgePruning() || current.getParent() == null) {
            return evaluator.getNeighbors(current, neighbors);
        }

        return evaluator.getNeighbors(current, current.getParent(), neighbors);
    }

    private int getNeighbors(SearchRecord current, PathNode[] neighbors) {
        if (!features.parentEdgePruning() || current.parent() == null) {
            return evaluator.getNeighbors(current.node(), neighbors);
        }

        return evaluator.getNeighbors(current.node(), current.parent().node(), neighbors);
    }

    private int getPredecessors(SearchRecord current, PathNode[] predecessors) {
        if (!features.parentEdgePruning() || current.parent() == null) {
            return evaluator.getPredecessors(current.node(), predecessors);
        }

        return evaluator.getPredecessors(current.node(), current.parent().node(), predecessors);
    }

    private float heuristic(PathNode from, PathNode to, SearchConfig searchConfig) {
        var dx = (float) (to.getX() - from.getX());
        var dy = (float) (to.getY() - from.getY()) * searchConfig.elevationWeight();
        var dz = (float) (to.getZ() - from.getZ());

        return (float) Math.sqrt(dx * dx + dy * dy + dz * dz) * searchConfig.heuristicWeight();
    }

    private record BidirectionalExpansion(
        @Nullable SearchRecord forwardRecord,
        @Nullable BidirectionalMeet meet
    ) {}

    private record BidirectionalMeet(
        SearchRecord forwardRecord,
        SearchRecord backwardRecord
    ) {}

    private record SearchRecord(
        PathNode node,
        @Nullable SearchRecord parent,
        float gCost,
        float hCost
    ) implements Comparable<SearchRecord> {

        private float totalCost() {
            return gCost + hCost;
        }

        @Override
        public int compareTo(SearchRecord other) {
            return Float.compare(totalCost(), other.totalCost());
        }
    }

    // --- Path post-processing pipeline ---

    private BLibPath buildPath(PathNode endNode, boolean reached, SearchConfig searchConfig) {
        var nodes = reconstructNodes(endNode, searchConfig);

        return new BLibPath(nodes, reached);
    }

    private List<PathNode> reconstructNodes(PathNode endNode, SearchConfig searchConfig) {
        var nodes = new ArrayList<PathNode>();
        var current = endNode;

        while (current != null && nodes.size() < searchConfig.maxPathLength()) {
            nodes.add(current);
            current = current.getParent();
        }

        Collections.reverse(nodes);

        return nodes;
    }
}
