package com.blib.api.common.pathfinding.v1.navigator;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;
import java.util.function.Supplier;

import com.blib.api.common.pathfinding.v1.feature.PathfindingFeature;
import com.blib.api.common.pathfinding.v1.feature.PathfindingFeatures;
import com.blib.api.common.pathfinding.v1.terrain.TerrainType;

/**
 * Owns target anchoring, target projection, projection stabilization, and target-change checks for path navigation.
 */
final class PathNavigationTargetComponent implements PathNavigationAnchorResolver {

    private static final double MIN_TARGET_MOVE_DISTANCE_SQUARED = 9.0;

    private static final double TARGET_PROJECTION_REUSE_DISTANCE_SQUARED = 1.0;

    private static final double ANCHOR_Y_EPSILON = 1.0E-5;

    private static final int TARGET_PROJECTION_MIN_VERTICAL_SCAN = 32;

    private static final int TARGET_PROJECTION_MAX_VERTICAL_SCAN = 128;

    private final LevelReader level;

    private final PathNavigatorConfig config;

    private final PathNavigationStateComponent state;

    private final PathNavigationSpaceQuery spaceQuery;

    private final Supplier<PathfindingFeatures> activeFeaturesSupplier;

    private final Consumer<PathfindingFeature> featureUsageConsumer;

    private @Nullable BlockPos lastComputedTargetPos;

    private @Nullable BlockPos lastComputedRawTargetPos;

    private @Nullable BlockPos lastProjectionRawTargetPos;

    private @Nullable BlockPos lastProjectionTargetPos;

    PathNavigationTargetComponent(
        LevelReader level,
        PathNavigatorConfig config,
        PathNavigationStateComponent state,
        PathNavigationSpaceQuery spaceQuery,
        Supplier<PathfindingFeatures> activeFeaturesSupplier,
        Consumer<PathfindingFeature> featureUsageConsumer
    ) {
        this.level = level;
        this.config = config;
        this.state = state;
        this.spaceQuery = spaceQuery;
        this.activeFeaturesSupplier = activeFeaturesSupplier;
        this.featureUsageConsumer = featureUsageConsumer;
    }

    BlockPos resolveAndStoreTarget(BlockPos entityPos, BlockPos rawTarget) {
        return resolveSearchTarget(entityPos, rawTarget);
    }

    void updateTarget(BlockPos newRawTarget) {
        if (state.currentRequest() == null) {
            return;
        }

        var entityPos = state.hasLastEntityPosition
            ? entityAnchorPos(state.lastEntityX, state.lastEntityY, state.lastEntityZ)
            : null;

        var searchTarget = entityPos != null ? resolveSearchTarget(entityPos, newRawTarget) : newRawTarget;

        this.state.updateLifecycleTarget(newRawTarget, searchTarget);
    }

    void recordComputedTarget(BlockPos searchTarget, BlockPos rawTarget) {
        this.lastComputedTargetPos = searchTarget;
        this.lastComputedRawTargetPos = rawTarget;
    }

    void recordPrefixReuse(BlockPos target) {
        recordComputedTarget(target, activeRawTargetPos());
    }

    void clearActiveTarget() {
        lastComputedRawTargetPos = null;
        lastProjectionRawTargetPos = null;
        lastProjectionTargetPos = null;
    }

    boolean hasTargetMovedForRecalculation() {
        return hasTargetMovedForRecalculation(0.0);
    }

    /**
     * Oct 6 - chase budget: as above, but neither the search target nor the raw target counts as moved until it has
     * gone at least {@code sqrt(minMoveSquared)} blocks. 0 is the old behaviour exactly.
     */
    boolean hasTargetMovedForRecalculation(double minMoveSquared) {
        var searchTarget = state.currentSearchTarget();

        if (searchTarget == null) {
            return false;
        }

        return lastComputedTargetPos == null
            || searchTarget.distSqr(lastComputedTargetPos) >= Math.max(MIN_TARGET_MOVE_DISTANCE_SQUARED, minMoveSquared)
            || hasRawTargetMovedForRecalculation(minMoveSquared);
    }

    BlockPos activeRawTargetPos() {
        var rawTarget = state.currentRawTarget();

        if (rawTarget == null) {
            throw new IllegalStateException("Path navigator has no active raw target");
        }

        return rawTarget;
    }

    public BlockPos entityAnchorPos(double entityX, double entityY, double entityZ) {
        var centerOffset = nodeCenterOffset();
        var anchor = BlockPos.containing(
            entityX - centerOffset + 0.5,
            entityY + ANCHOR_Y_EPSILON,
            entityZ - centerOffset + 0.5
        );

        // Nov 12 - a body pressed against a fence is in the fence's block, on one side of it. See the query.
        // ⚠ (fourth review pass) Only for a body that fits one block: a wider one's anchor is the CORNER block of
        // its footprint, not the block its middle is in, and the rule's arithmetic is about the middle.
        return centerOffset == 0.5 ? spaceQuery.cellOnBodySideOfThinWall(anchor, entityX, entityY, entityZ) : anchor;
    }

    public BlockPos targetAnchorPos(double targetX, double targetY, double targetZ) {
        var centerOffset = nodeCenterOffset();
        var anchor = BlockPos.containing(
            targetX - centerOffset + 0.5,
            targetY + ANCHOR_Y_EPSILON,
            targetZ - centerOffset + 0.5
        );

        // Nov 12 - a target leaning on a railing is in the fence's own block, where nothing can stand: [log] "search to
        // 1053, 78, 78: reached (... ends 1053,79,78 GROUND)" - a route to the TOP of the fence the marine stood
        // behind.
        // The goal is the block on the target's side of it.
        if (centerOffset == 0.5) {
            anchor = spaceQuery.cellOnBodySideOfThinWall(anchor, targetX, targetY, targetZ);
        }

        // Nov 11 - the exact position is only known here; isRawTargetGrounded gets the cell alone. See there.
        heldTargetAnchor = spaceQuery.restsOnBlockInOwnCell(targetX, targetY, targetZ) ? anchor : null;

        return anchor;
    }

    /**
     * The anchor last made by {@link #targetAnchorPos} from a position whose feet were resting on a block in their own
     * cell (or holding a ladder or vine there), or null. Server thread only, like every target update.
     */
    private @Nullable BlockPos heldTargetAnchor;

    private BlockPos resolveSearchTarget(BlockPos entityPos, BlockPos rawTarget) {
        if (!usesGroundedTargetProjection()) {
            return rawTarget;
        }

        // ⚠ Oct 23 - A TARGET IN AN UNLOADED CHUNK IS NOT PROJECTED. Projection scans down the target's column and in
        // rings around it, and every one of those block reads loaded (or generated) the chunk - then the chunk was
        // dropped and the next re-plan, a few ticks later, loaded it again. The search itself now treats unloaded
        // ground as solid, so the raw target is passed on and the mob heads toward it as far as the loaded world goes.
        if (!level.hasChunkAt(rawTarget)) {
            return rawTarget;
        }

        if (!shouldProjectRawTarget(rawTarget)) {
            lastProjectionRawTargetPos = rawTarget;
            lastProjectionTargetPos = rawTarget;
            return rawTarget;
        }

        var reusedProjection = reuseStableProjection(rawTarget);

        if (reusedProjection != null) {
            markFeatureUsed(PathfindingFeature.GROUNDED_TARGET_PROJECTION);
            return reusedProjection;
        }

        var projectedTarget = findGroundedTargetProjection(entityPos, rawTarget);

        if (projectedTarget == null) {
            lastProjectionRawTargetPos = rawTarget;
            lastProjectionTargetPos = rawTarget;
            return rawTarget;
        }

        var stabilizedTarget = stabilizeProjectedTarget(rawTarget, projectedTarget);

        if (!stabilizedTarget.equals(rawTarget)) {
            markFeatureUsed(PathfindingFeature.GROUNDED_TARGET_PROJECTION);
        }

        return stabilizedTarget;
    }

    private @Nullable BlockPos reuseStableProjection(BlockPos rawTarget) {
        if (
            lastProjectionRawTargetPos == null
                || lastProjectionTargetPos == null
                || lastProjectionTargetPos.equals(lastProjectionRawTargetPos)
                || rawTarget.getY() != lastProjectionRawTargetPos.getY()
                || horizontalDistanceSquared(rawTarget, lastProjectionRawTargetPos) >= TARGET_PROJECTION_REUSE_DISTANCE_SQUARED
                || !isProjectionTargetCandidate(lastProjectionTargetPos)
        ) {
            return null;
        }

        lastProjectionRawTargetPos = rawTarget;

        return lastProjectionTargetPos;
    }

    private boolean usesGroundedTargetProjection() {
        return activePathfindingFeatures().groundedTargetProjection() && !config.getEvaluatorConfig().canFly();
    }

    private @Nullable BlockPos findGroundedTargetProjection(BlockPos entityPos, BlockPos rawTarget) {
        var radius = targetProjectionHorizontalRadius();
        var minY = Math.max(
            level.getMinBuildHeight(),
            rawTarget.getY() - targetProjectionVerticalScan(entityPos, rawTarget)
        );

        for (var y = rawTarget.getY(); y >= minY; y--) {
            var candidate = findProjectionCandidateAtY(rawTarget.getX(), y, rawTarget.getZ(), radius);

            if (candidate != null) {
                return candidate;
            }
        }

        return null;
    }

    private @Nullable BlockPos findProjectionCandidateAtY(int centerX, int y, int centerZ, int radius) {
        for (var ring = 0; ring <= radius; ring++) {
            for (var dx = -ring; dx <= ring; dx++) {
                for (var dz = -ring; dz <= ring; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) {
                        continue;
                    }

                    var candidate = new BlockPos(centerX + dx, y, centerZ + dz);

                    if (isProjectionTargetCandidate(candidate)) {
                        return candidate;
                    }
                }
            }
        }

        return null;
    }

    private BlockPos stabilizeProjectedTarget(BlockPos rawTarget, BlockPos projectedTarget) {
        if (projectedTarget.equals(rawTarget)) {
            lastProjectionRawTargetPos = rawTarget;
            lastProjectionTargetPos = projectedTarget;
            return projectedTarget;
        }

        if (
            lastProjectionRawTargetPos != null
                && lastProjectionTargetPos != null
                && rawTarget.getY() == lastProjectionRawTargetPos.getY()
                && lastProjectionTargetPos.getY() == projectedTarget.getY()
                && horizontalDistanceSquared(rawTarget, lastProjectionRawTargetPos) < TARGET_PROJECTION_REUSE_DISTANCE_SQUARED
                && horizontalDistanceSquared(projectedTarget, lastProjectionTargetPos) < TARGET_PROJECTION_REUSE_DISTANCE_SQUARED
                && isProjectionTargetCandidate(lastProjectionTargetPos)
        ) {
            lastProjectionRawTargetPos = rawTarget;
            return lastProjectionTargetPos;
        }

        lastProjectionRawTargetPos = rawTarget;
        lastProjectionTargetPos = projectedTarget;

        return projectedTarget;
    }

    private boolean isProjectionTargetCandidate(BlockPos candidate) {
        // Rings around a loaded target can still reach into an unloaded neighbour; those cells are never candidates.
        if (!level.hasChunkAt(candidate)) {
            return false;
        }
        return isGroundProjectionTarget(candidate) || isWaterProjectionTarget(candidate);
    }

    private boolean shouldProjectRawTarget(BlockPos rawTarget) {
        return !isRawTargetGrounded(rawTarget) && !isRawTargetSwimmable(rawTarget);
    }

    private boolean isRawTargetGrounded(BlockPos rawTarget) {
        var center = anchorCenter(rawTarget);
        var x = (int) Math.floor(center.x);
        var z = (int) Math.floor(center.z);

        // 🚨 Nov 11 - STANDING ON A SLAB, A STAIR OR A CAMPFIRE IS STANDING ON SOMETHING. [tester, log + video] a
        // marine
        // on the roof of a little fenced gatehouse - a roof of campfires - and every xenomorph, wherever it started,
        // went to one cell INSIDE the gatehouse three blocks below him and stayed there: "they all swarm underneath
        // instead of trying to climb literally anywhere else". 2,960 of that session's searches were to that one cell,
        // and it was never where the marine was. A target's cell is the block its FEET are in. Feet on a campfire
        // (7/16 high), a bottom slab or the low half of a stair are inside that block's own cell, and "is it standing
        // on anything?" only ever looked at the block BELOW that cell for a top flush with the cell's floor. Over a
        // room - which is what a slab roof, a stair roof or this campfire roof is - that block is air, so the target
        // counted as hanging in mid-air and was projected straight down to the first floor beneath it. The mob was
        // sent UNDER its prey, arrived, could not reach it, and asked for the same route again for ever.
        // A target whose feet rest on the top of a block inside its own cell is standing on it: it is passed to the
        // search as it is, and the search's own goal resolution puts the goal on top of that block. The same for a
        // ladder or a vine: prey climbing one is on it, not falling past it - it used to be met at the foot.
        //
        // ⚠ THE EXACT HEIGHT DECIDES IT, NOT "THE CELL HAS A BLOCK IN IT" (review, same day). Mobs are not the only
        // things routed to: hive work routes to BLOCKS - an anchor to break, a vent in a wall - by the block's own
        // position, and for a block mounted on a wall or a ceiling the old answer ("nothing under it: go to the floor
        // beneath") is exactly what gets the worker to it. A block's position is the bottom or the middle of its cell;
        // feet standing on something are level with the top of one of its collision boxes. Only the second is held.
        return spaceQuery.hasSupportAt(x, rawTarget.getY(), z) || rawTarget.equals(heldTargetAnchor);
    }

    private boolean isRawTargetSwimmable(BlockPos rawTarget) {
        if (!activePathfindingFeatures().waterPathfinding() || !spaceQuery.isTerrainAllowed(TerrainType.WATER)) {
            return false;
        }

        var center = anchorCenter(rawTarget);
        var cursor = new BlockPos(
            (int) Math.floor(center.x),
            rawTarget.getY(),
            (int) Math.floor(center.z)
        );

        return level.getBlockState(cursor).getFluidState().is(FluidTags.WATER);
    }

    private boolean isGroundProjectionTarget(BlockPos candidate) {
        if (!spaceQuery.isTerrainAllowed(TerrainType.GROUND)) {
            return false;
        }

        var center = anchorCenter(candidate);
        var entityWidth = projectionEntityWidth();

        if (!spaceQuery.hasEntitySupport(center, entityWidth)) {
            return false;
        }

        if (spaceQuery.isEntityBoxClear(center, entityWidth, projectionEntityHeight(), false)) {
            return true;
        }

        return usesCrawling()
            && spaceQuery.isEntityBoxClear(center, entityWidth, projectionCrawlHeight(), false);
    }

    private boolean isWaterProjectionTarget(BlockPos candidate) {
        if (
            !activePathfindingFeatures().waterPathfinding()
                || !spaceQuery.isTerrainAllowed(TerrainType.WATER)
                || !hasWaterFootprint(candidate)
        ) {
            return false;
        }

        return spaceQuery.isEntityBoxClear(
            anchorCenter(candidate),
            projectionEntityWidth(),
            projectionEntityHeight(),
            true
        );
    }

    private boolean hasWaterFootprint(BlockPos candidate) {
        var footprintWidth = projectionFootprintCellWidth();
        var cursor = new BlockPos.MutableBlockPos();

        for (var x = candidate.getX(); x < candidate.getX() + footprintWidth; x++) {
            for (var z = candidate.getZ(); z < candidate.getZ() + footprintWidth; z++) {
                cursor.set(x, candidate.getY(), z);

                if (!level.getBlockState(cursor).getFluidState().is(FluidTags.WATER)) {
                    return false;
                }
            }
        }

        return true;
    }

    private int targetProjectionHorizontalRadius() {
        return Math.min(3, Math.max(1, config.getEvaluatorConfig().getEntityWidth() + 1));
    }

    private int targetProjectionVerticalScan(BlockPos entityPos, BlockPos rawTarget) {
        var configuredScan = Math.max(
            TARGET_PROJECTION_MIN_VERTICAL_SCAN,
            config.getEvaluatorConfig().getMaxFallDistance()
        );
        var entityDeltaScan = Math.abs(rawTarget.getY() - entityPos.getY())
            + config.getEvaluatorConfig().getMaxFallDistance();

        return Math.min(TARGET_PROJECTION_MAX_VERTICAL_SCAN, Math.max(configuredScan, entityDeltaScan));
    }

    private int projectionFootprintCellWidth() {
        if (!activePathfindingFeatures().footprintClearance()) {
            return 1;
        }

        return Math.max(1, config.getEvaluatorConfig().getEntityWidth());
    }

    private float projectionEntityWidth() {
        var configuredWidth = Math.max(1.0f, (float) config.getEvaluatorConfig().getEntityWidth());

        return state.hasLastEntityPosition ? Math.max(configuredWidth, state.lastEntityWidth) : configuredWidth;
    }

    private float projectionEntityHeight() {
        return Math.max(1.0f, (float) config.getEvaluatorConfig().getEntityHeight());
    }

    private float projectionCrawlHeight() {
        return Math.max(1.0f, (float) config.getEvaluatorConfig().getCrawlConfig().crawlHeight());
    }

    private boolean usesCrawling() {
        return activePathfindingFeatures().crawlThroughGaps() && config.getEvaluatorConfig().getCrawlConfig().enabled();
    }

    private Vec3 anchorCenter(BlockPos anchorPos) {
        var centerOffset = nodeCenterOffset();

        return new Vec3(anchorPos.getX() + centerOffset, anchorPos.getY(), anchorPos.getZ() + centerOffset);
    }

    private double horizontalDistanceSquared(BlockPos left, BlockPos right) {
        var dx = left.getX() - right.getX();
        var dz = left.getZ() - right.getZ();

        return dx * dx + dz * dz;
    }

    private boolean hasRawTargetMovedForRecalculation(double minMoveSquared) {
        var rawTarget = state.currentRawTarget();

        if (rawTarget == null || lastComputedRawTargetPos == null) {
            return false;
        }

        var threshold = usesGroundedTargetProjection() && shouldProjectRawTarget(rawTarget)
            ? TARGET_PROJECTION_REUSE_DISTANCE_SQUARED
            : MIN_TARGET_MOVE_DISTANCE_SQUARED;

        return rawTarget.distSqr(lastComputedRawTargetPos) >= Math.max(threshold, minMoveSquared);
    }

    private PathfindingFeatures activePathfindingFeatures() {
        return activeFeaturesSupplier.get();
    }

    private void markFeatureUsed(PathfindingFeature feature) {
        featureUsageConsumer.accept(feature);
    }

    private double nodeCenterOffset() {
        return Math.max(1, config.getEvaluatorConfig().getEntityWidth()) / 2.0;
    }
}
