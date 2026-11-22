package com.blib.api.common.pathfinding.v1.navigator;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import com.blib.api.common.pathfinding.v1.cache.TerrainClassificationCache;
import com.blib.api.common.pathfinding.v1.evaluator.UnifiedTerrainEvaluator;
import com.blib.api.common.pathfinding.v1.feature.PathfindingFeature;
import com.blib.api.common.pathfinding.v1.feature.PathfindingFeatures;
import com.blib.api.common.pathfinding.v1.search.BLibPathFinder;
import com.blib.api.common.pathfinding.v1.search.SegmentedPathPlanner;

/**
 * Standalone path navigator. Manages path planning, following, stuck detection, and terrain transition callbacks. Does
 * not extend any Minecraft class.
 * <p>
 * The consuming code calls {@link #tick(double, double, double, float, float)} each tick with the entity's exact
 * position and bounding box dimensions. The navigator advances along the path and exposes the next waypoint through
 * {@link #getState()}. The calling code is responsible for actually moving the entity toward the waypoint.
 * </p>
 */
public final class PathNavigator implements PathNavigatorApi {

    private final PathNavigatorConfig config;

    private final PathNavigationStateComponent state;

    private final PathNavigationTargetComponent targets;

    private final PathNavigationFeatureComponent featureControl;

    private final PathNavigationRuntimeConfigComponent runtimeConfig;

    private final PathNavigationPostureComponent postureView;

    private final PathNavigationWaypointFollower waypointFollower;

    private final PathNavigationTransitionDispatcher transitionDispatcher;

    private final PathNavigationProgressTracker progressTracker;

    private final PathNavigationPlanningComponent planning;

    /** Nov 9 - kept so the mob can switch the climbing pass on and off; see {@link #setSurfaceClimbAllowed}. */
    private final BLibPathFinder pathFinder;

    public PathNavigator(LevelReader level, PathNavigatorConfig config) {
        this(level, config, null);
    }

    public PathNavigator(LevelReader level, PathNavigatorConfig config, @Nullable TerrainClassificationCache classificationCache) {
        this.config = config;
        var pathFinder = this.pathFinder = new BLibPathFinder(
            new UnifiedTerrainEvaluator(config.getEvaluatorConfig(), classificationCache),
            config.getSearchConfig(),
            classificationCache
        );
        var failureBackoff = new PathNavigationFailureBackoff(level);
        this.state = new PathNavigationStateComponent(
            pathFinder::getLastSearchSnapshot,
            this::resolveCurrentTargetCenter,
            this::resolveCanOpenDoors,
            failureBackoff::cooldownClock
        );
        this.runtimeConfig = new PathNavigationRuntimeConfigComponent(
            config,
            pathFinder::setSearchConfig,
            pathFinder::setTuning,
            pathFinder::setExcludedTerrains,
            this::invalidateActivePathForReplan
        );
        this.featureControl = new PathNavigationFeatureComponent(
            config.getDefaultFeatures(),
            pathFinder::setFeatures,
            pathFinder::setDebugCaptureEnabled,
            this::invalidateActivePathForFeatureChange
        );
        this.postureView = new PathNavigationPostureComponent(
            config,
            state,
            this::activePathfindingFeatures,
            this::markFeatureUsed
        );
        var spaceQuery = new PathNavigationSpaceQuery(level, config, runtimeConfig::getExcludedTerrains);
        this.transitionDispatcher = new PathNavigationTransitionDispatcher(config, state);
        this.waypointFollower = new PathNavigationWaypointFollower(
            config,
            state,
            spaceQuery,
            this::activePathfindingFeatures,
            this::markFeatureUsed,
            this::markProgress,
            transitionDispatcher::fireTransitionHandlers
        );
        this.progressTracker = new PathNavigationProgressTracker(
            state,
            waypointFollower,
            runtimeConfig::getStuckTimeoutInTicks,
            this::activePathfindingFeatures,
            this::markFeatureUsed
        );
        this.targets = new PathNavigationTargetComponent(
            level,
            config,
            state,
            spaceQuery,
            this::activePathfindingFeatures,
            this::markFeatureUsed
        );
        pathFinder.setTuning(runtimeConfig.getPathfindingTuning());
        var planner = classificationCache != null
            ? new SegmentedPathPlanner(pathFinder)
            : null;
        pathFinder.setFeatures(featureControl.getDefaultPathfindingFeatures());
        this.planning = new PathNavigationPlanningComponent(
            level,
            state,
            pathFinder,
            planner,
            targets,
            featureControl,
            runtimeConfig,
            failureBackoff,
            waypointFollower,
            progressTracker,
            this::resetProgressTracking
        );
    }

    /**
     * Creates a navigation request for the target position. The request begins only when
     * {@link PathNavigationRequest#start()} is called.
     */
    public PathNavigationRequest navigateTo(BlockPos entityPos, BlockPos target) {
        return new PathNavigationRequestComponent(planning, entityPos, target, null);
    }

    /**
     * Advances the navigator one tick. Call this every tick with the entity's exact position. The navigator checks
     * waypoint proximity using per-axis distance and entity dimensions, advances the path, fires transition handlers,
     * and detects stuck conditions.
     *
     * @param entityX      exact X position of the entity
     * @param entityY      exact Y position of the entity (feet)
     * @param entityZ      exact Z position of the entity
     * @param entityWidth  bounding box width of the entity
     * @param entityHeight bounding box height of the entity
     */
    public void tick(
        double entityX,
        double entityY,
        double entityZ,
        float entityWidth,
        float entityHeight
    ) {
        state.tickCount++;
        state.lastEntityX = entityX;
        state.lastEntityY = entityY;
        state.lastEntityZ = entityZ;
        state.hasLastEntityPosition = true;
        state.lastEntityWidth = entityWidth;
        state.lastEntityHeight = entityHeight;
        planning.checkPendingPath();

        planning.handleQueuedRepath(entityX, entityY, entityZ);

        // Advance to next segment if current path is done but route hasn't reached the final target.
        planning.advanceSegmentIfNeeded(entityX, entityY, entityZ);
        state.refreshTerminalLifecycle();

        if (!state.hasActivePath()) {
            return;
        }

        var entityAnchorPos = targets.entityAnchorPos(entityX, entityY, entityZ);

        // Nov 11 - a body hanging from a ceiling is measured from where the route has it, not from where it hangs.
        waypointFollower.advanceWaypoints(entityX, entityY - surfaceHangLift, entityZ, entityWidth, entityHeight);

        // After waypoint advancement, check again for segment transition.
        planning.advanceSegmentIfNeeded(entityX, entityY, entityZ);
        state.refreshTerminalLifecycle();

        if (!state.hasActivePath()) {
            return;
        }

        detectStuck(entityAnchorPos, entityX, entityY, entityZ, entityWidth, entityHeight);
        planning.checkRecalculate(entityAnchorPos, entityX, entityY, entityZ, entityWidth, entityHeight);
    }

    /**
     * Stops navigation and clears the current path.
     */
    public void stop() {
        planning.stopPlanning();

        targets.clearActiveTarget();
        progressTracker.clearStuckReplanHistory();
        featureControl.clearActivePathfindingFeatures();
        resetProgressTracking();
        state.enterIdle();
    }

    public void requestReplan() {
        invalidateActivePathForReplan();
    }

    /**
     * Nov 10 - leaves one cell out of this navigator's searches for a while: a spot the mob tried to move into and
     * could not. Call {@link #requestReplan} after it for a new route that goes round it.
     *
     * @param pos   the cell
     * @param ticks for how many ticks
     */
    @Override
    public void avoidCellFor(net.minecraft.core.BlockPos pos, int ticks) {
        planning.avoidCell(pos, ticks);
    }

    @Override
    public void setSurfaceHangLift(double lift) {
        surfaceHangLift = Math.max(0.0, lift);
    }

    /** Nov 11 - how far above the hold it is heading for the body hangs under a ceiling, in blocks. */
    private double surfaceHangLift;

    public PathNavigationState getState() {
        return state;
    }

    public PathNavigationPostureView getPostureView() {
        return postureView;
    }

    public PathNavigationAnchorResolver getAnchorResolver() {
        return targets;
    }

    /**
     * Nov 9 - allows or forbids climbing walls and ceilings for this navigator's searches. Climbing only ever happens
     * for a mob whose evaluator config has a {@link com.blib.api.common.pathfinding.v1.evaluator.PathSurfaceConfig},
     * and even then only when the ordinary search cannot reach the target or reaches one above only by a long detour -
     * so a mob turns this on for the requests where climbing is the point (chasing something) and off otherwise.
     * <p>
     * Turning it ON replans at once, with any failure cooldown cleared: a target given up as unreachable on foot may be
     * reachable by climbing. Turning it off replans only a route that actually climbs.
     *
     * @param allowed true to allow the climbing pass
     */
    public void setSurfaceClimbAllowed(boolean allowed) {
        if (pathFinder.isSurfaceClimbAllowed() == allowed) {
            return;
        }

        pathFinder.setSurfaceClimbAllowed(allowed);

        if (allowed) {
            planning.invalidateActivePathForReplan(true);
            return;
        }

        var path = state.getCurrentPath();

        if (path != null && pathLeavesTheFloor(path)) {
            planning.invalidateActivePathForReplan(false);
        }
    }

    /**
     * Nov 9 - aims this navigator's searches at a hold on a wall or ceiling - the requested target cell, or the nearest
     * hold within three blocks above or below it - instead of the floor. Needs climbing allowed
     * ({@link #setSurfaceClimbAllowed}) to do anything. A change re-plans at once.
     *
     * @param preferred true to aim at a hold
     */
    public void setSurfaceGoalPreferred(boolean preferred) {
        if (pathFinder.isSurfaceGoalPreferred() == preferred) {
            return;
        }

        pathFinder.setSurfaceGoalPreferred(preferred);
        planning.invalidateActivePathForReplan(preferred);
    }

    /**
     * Nov 10 - the level an aquatic mob prefers to swim at - [stated] aquamorphs swim "at the level of their hive when
     * [they] have one". A soft preference applied to new searches; {@link Integer#MIN_VALUE} for none.
     *
     * @param y the preferred feet Y
     */
    public void setPreferredSwimLevel(int y) {
        pathFinder.setPreferredSwimLevel(y);
    }

    /**
     * Nov 10 - turns climb logging on or off for this navigator's searches. The mob calls it with
     * {@code SurfaceClimbDebug.tagIfWatched(this)} whenever it refreshes its climb permission.
     *
     * @param tag      the mob's climb-log tag, or null when nobody is watching it
     * @param entityId the mob's entity id
     */
    public void setClimbDebugTag(@org.jetbrains.annotations.Nullable String tag, int entityId) {
        pathFinder.setClimbDebugTag(tag, entityId);
    }

    /** {@return whether climbing is currently allowed for this navigator's searches} */
    public boolean isSurfaceClimbAllowed() {
        return pathFinder.isSurfaceClimbAllowed();
    }

    private static boolean pathLeavesTheFloor(com.blib.api.common.pathfinding.v1.path.BLibPath path) {
        for (var node : path.getNodes()) {
            if (node.isSurface() || node.isMantle()) {
                return true;
            }
        }

        return false;
    }

    private @Nullable Vec3 resolveCurrentTargetCenter() {
        if (!state.hasActivePath()) {
            return null;
        }

        return waypointFollower.resolveCurrentTargetCenter();
    }

    private boolean resolveCanOpenDoors() {
        return activePathfindingFeatures().doorOpening() && config.getEvaluatorConfig().canOpenDoors();
    }

    public PathNavigationFeatureControl getFeatureControl() {
        return featureControl;
    }

    public PathNavigationRuntimeConfig getRuntimeConfig() {
        return runtimeConfig;
    }

    /**
     * Updates the destination without forcing an immediate path recomputation. The navigator will recompute the path on
     * its next recalculation cycle using this updated target.
     */
    public void updateTarget(BlockPos newRawTarget) {
        targets.updateTarget(newRawTarget);
    }

    private PathfindingFeatures activePathfindingFeatures() {
        return featureControl.getPathfindingFeatures();
    }

    private void invalidateActivePathForReplan() {
        planning.invalidateActivePathForReplan();
    }

    private void invalidateActivePathForFeatureChange() {
        planning.invalidateActivePathForReplan(true);
    }

    private void detectStuck(
        BlockPos entityAnchorPos,
        double entityX,
        double entityY,
        double entityZ,
        float entityWidth,
        float entityHeight
    ) {
        var decision = progressTracker.detectStuck(
            entityAnchorPos,
            entityX,
            entityY,
            entityZ,
            entityWidth,
            entityHeight
        );

        if (decision == PathNavigationProgressTracker.StuckDecision.NONE) {
            return;
        }

        // Nov 10 - STUCK ON A CLIMB: GO ROUND THE STEP IT CANNOT TAKE. A stuck re-plan from the same spot finds the
        // same
        // route, so a climber blocked on a wall re-planned straight back into the block in its way and then gave up
        // ([tester] "if there is a block in their way as they ascend they are getting stuck still"). When the step it
        // is
        // stuck on is a climbing one (to or from a hold), that cell is left out of its searches for ten seconds, and
        // the
        // re-plan goes round it. Walking routes are untouched.
        var stuckOn = state.getCurrentNode();
        var path = state.getCurrentPath();

        if (stuckOn != null && path != null) {
            var index = path.getCurrentNodeIndex();
            var previous = index > 0 ? path.getNode(index - 1) : null;

            if (stuckOn.isSurface() || (previous != null && previous.isSurface())) {
                planning.avoidCell(
                    new net.minecraft.core.BlockPos(stuckOn.getX(), stuckOn.getY(), stuckOn.getZ()),
                    STUCK_CLIMB_AVOID_TICKS
                );
            }
        }

        if (decision == PathNavigationProgressTracker.StuckDecision.STOP) {
            planning.recordFailure(entityAnchorPos);
            stop();
            return;
        }

        planning.replanAfterStuck(entityAnchorPos);
    }

    private void markProgress() {
        progressTracker.markProgress();
    }

    /** How long a climbing step the mob got stuck on stays out of its searches: ten seconds. */
    private static final int STUCK_CLIMB_AVOID_TICKS = 200;

    public void markPathProgress() {
        markProgress();
    }

    private void resetProgressTracking() {
        progressTracker.resetProgressTracking();
        waypointFollower.reset();
    }

    public void markPathfindingFeatureUsed(PathfindingFeature feature) {
        featureControl.markFeatureUsed(feature);
    }

    private void markFeatureUsed(PathfindingFeature feature) {
        featureControl.markFeatureUsed(feature);
    }

}
