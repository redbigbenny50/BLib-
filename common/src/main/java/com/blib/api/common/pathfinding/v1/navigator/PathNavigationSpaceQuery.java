package com.blib.api.common.pathfinding.v1.navigator;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import java.util.function.Supplier;

import com.blib.api.common.pathfinding.v1.terrain.TerrainType;

/**
 * Shared world-space collision, support, and terrain queries used by path navigation components.
 */
final class PathNavigationSpaceQuery {

    private static final double COLLISION_EPSILON = 1.0E-7;

    // How close a collision top must be to the entity's feet to count as footing. A resting entity's feet coincide
    // with the support top; this small band absorbs collision-resolution jitter and slight sink (soul sand, mud).
    private static final double SURFACE_CONTACT_TOLERANCE = 0.06;

    private final LevelReader level;

    private final PathNavigatorConfig config;

    private final Supplier<@Nullable Set<TerrainType>> excludedTerrainsSupplier;

    PathNavigationSpaceQuery(
        LevelReader level,
        PathNavigatorConfig config,
        Supplier<@Nullable Set<TerrainType>> excludedTerrainsSupplier
    ) {
        this.level = level;
        this.config = config;
        this.excludedTerrainsSupplier = excludedTerrainsSupplier;
    }

    boolean isTerrainAllowed(TerrainType terrainType) {
        var excludedTerrains = excludedTerrainsSupplier.get();

        return config.getEvaluatorConfig().getSupportedTerrains().contains(terrainType)
            && (excludedTerrains == null || !excludedTerrains.contains(terrainType));
    }

    boolean isEntityBoxClear(Vec3 feetCenter, float entityWidth, float entityHeight) {
        return isEntityBoxClear(feetCenter, entityWidth, entityHeight, false);
    }

    boolean isEntityBoxClear(Vec3 feetCenter, float entityWidth, float entityHeight, boolean allowLiquids) {
        var halfWidth = entityWidth / 2.0d;
        var entityBox = new AABB(
            feetCenter.x - halfWidth,
            feetCenter.y,
            feetCenter.z - halfWidth,
            feetCenter.x + halfWidth,
            feetCenter.y + entityHeight,
            feetCenter.z + halfWidth
        ).deflate(COLLISION_EPSILON, 0.0, COLLISION_EPSILON);

        var minX = (int) Math.floor(entityBox.minX);
        var minY = (int) Math.floor(entityBox.minY);
        var minZ = (int) Math.floor(entityBox.minZ);
        var maxX = (int) Math.floor(entityBox.maxX - COLLISION_EPSILON);
        var maxY = (int) Math.floor(entityBox.maxY - COLLISION_EPSILON);
        var maxZ = (int) Math.floor(entityBox.maxZ - COLLISION_EPSILON);
        var cursor = new BlockPos.MutableBlockPos();

        for (var x = minX; x <= maxX; x++) {
            for (var y = minY; y <= maxY; y++) {
                for (var z = minZ; z <= maxZ; z++) {
                    cursor.set(x, y, z);

                    var state = level.getBlockState(cursor);

                    if (state.liquid() && (!allowLiquids || !state.getFluidState().is(FluidTags.WATER))) {
                        return false;
                    }

                    var shape = state.getCollisionShape(level, cursor, CollisionContext.empty());

                    if (shape.isEmpty()) {
                        continue;
                    }

                    for (var blockBox : shape.toAabbs()) {
                        if (blockBox.move(cursor).intersects(entityBox)) {
                            return false;
                        }
                    }
                }
            }
        }

        return true;
    }

    boolean hasEntitySupport(Vec3 feetCenter, float entityWidth) {
        var halfWidth = entityWidth / 2.0d;
        var minX = (int) Math.floor(feetCenter.x - halfWidth + COLLISION_EPSILON);
        var minZ = (int) Math.floor(feetCenter.z - halfWidth + COLLISION_EPSILON);
        var maxX = (int) Math.floor(feetCenter.x + halfWidth - COLLISION_EPSILON);
        var maxZ = (int) Math.floor(feetCenter.z + halfWidth - COLLISION_EPSILON);

        for (var x = minX; x <= maxX; x++) {
            for (var z = minZ; z <= maxZ; z++) {
                if (!hasSupportAt(x, feetCenter.y, z)) {
                    return false;
                }
            }
        }

        return true;
    }

    boolean hasExpectedTerrain(Vec3 feetCenter, float entityWidth, TerrainType expectedTerrain) {
        var halfWidth = entityWidth / 2.0d;
        var minX = (int) Math.floor(feetCenter.x - halfWidth + COLLISION_EPSILON);
        var minZ = (int) Math.floor(feetCenter.z - halfWidth + COLLISION_EPSILON);
        var maxX = (int) Math.floor(feetCenter.x + halfWidth - COLLISION_EPSILON);
        var maxZ = (int) Math.floor(feetCenter.z + halfWidth - COLLISION_EPSILON);
        var y = (int) Math.floor(feetCenter.y);
        var cursor = new BlockPos.MutableBlockPos();
        var terrainClassifier = config.getEvaluatorConfig().getTerrainClassifier();

        for (var x = minX; x <= maxX; x++) {
            for (var z = minZ; z <= maxZ; z++) {
                cursor.set(x, y, z);

                var terrain = terrainClassifier.classify(level, cursor);

                if (terrain != expectedTerrain || !isTerrainAllowed(terrain)) {
                    return false;
                }
            }
        }

        return true;
    }

    /**
     * Returns the world Y of the walkable surface an entity actually rests on for a ground node whose feet-space block
     * sits at {@code nodeY}. Support blocks shorter than a full cube (bottom slabs, closed trapdoors, and any other
     * partial-height solid) let the entity settle below the integer node floor, so the raw node Y overstates where the
     * entity stands: a slab is 0.5 below, a closed trapdoor ~0.8125 below. Anchoring the waypoint to this real surface
     * keeps the follower's vertical-reach test and the mob's move-control target aligned with the entity's true
     * footing, which is what stops the in-place spin on partial blocks.
     * <p>
     * The tallest support beneath the footprint wins, because that is what physically holds the entity up. Falls back
     * to {@code nodeY} (offset 0, i.e. full-block behavior) when no solid support is found, so full blocks and any node
     * without a partial support behave exactly as before.
     * <p>
     * Nov 7 - [stated] "make sure the pathfinding recognizes these special shapes as walkable so they dont get stuck
     * spinning in place". Only the parts of each support block that lie UNDER THE FOOTPRINT count now - not the block's
     * single highest point. For flat footing (full blocks, slabs, trapdoors) and stairs under a mob's footprint the two
     * agree, so nothing changes there. For a block whose top varies across it - a facade slope, triangle, sideways
     * slope or outside corner - the highest point is the far edge, up to a whole block above where the mob really
     * stands; the waypoint then aimed overhead, the 0.9 grounded reach could not cover the gap at a slope's low end,
     * and the mob turned in place. A support block whose solid part is not under the footprint at all (the open half of
     * a vertical slab) is skipped.
     * </p>
     */
    double groundSurfaceY(double centerX, int nodeY, double centerZ, float entityWidth) {
        var halfWidth = entityWidth / 2.0d;
        var minX = (int) Math.floor(centerX - halfWidth + COLLISION_EPSILON);
        var minZ = (int) Math.floor(centerZ - halfWidth + COLLISION_EPSILON);
        var maxX = (int) Math.floor(centerX + halfWidth - COLLISION_EPSILON);
        var maxZ = (int) Math.floor(centerZ + halfWidth - COLLISION_EPSILON);
        var supportY = nodeY - 1;
        var cursor = new BlockPos.MutableBlockPos();
        var bestSurface = Double.NEGATIVE_INFINITY;
        var footMinX = centerX - halfWidth;
        var footMaxX = centerX + halfWidth;
        var footMinZ = centerZ - halfWidth;
        var footMaxZ = centerZ + halfWidth;

        for (var x = minX; x <= maxX; x++) {
            for (var z = minZ; z <= maxZ; z++) {
                cursor.set(x, supportY, z);

                var state = level.getBlockState(cursor);

                if (state.liquid()) {
                    continue;
                }

                var shape = state.getCollisionShape(level, cursor, CollisionContext.empty());

                if (shape.isEmpty()) {
                    continue;
                }

                // The highest box of this block that lies under the footprint (block-local coordinates).
                var blockX = x;
                var blockZ = z;
                var underFoot = new double[] { Double.NEGATIVE_INFINITY };
                shape.forAllBoxes((minBoxX, minBoxY, minBoxZ, maxBoxX, maxBoxY, maxBoxZ) -> {
                    if (
                        blockX + maxBoxX > footMinX + COLLISION_EPSILON
                            && blockX + minBoxX < footMaxX - COLLISION_EPSILON
                            && blockZ + maxBoxZ > footMinZ + COLLISION_EPSILON
                            && blockZ + minBoxZ < footMaxZ - COLLISION_EPSILON
                    ) {
                        underFoot[0] = Math.max(underFoot[0], maxBoxY);
                    }
                });

                if (underFoot[0] == Double.NEGATIVE_INFINITY) {
                    continue;
                }

                var top = Math.min(1.0d, Math.max(0.0d, underFoot[0]));

                bestSurface = Math.max(bestSurface, supportY + top);
            }
        }

        return bestSurface == Double.NEGATIVE_INFINITY ? nodeY : bestSurface;
    }

    /**
     * True when the entity's feet are resting on a solid collision surface (i.e. it is standing, not falling or
     * climbing). Unlike {@link #hasSupportAt} this is footprint-aware and tolerant of partial-block footing: it scans
     * the feet block and the one below, and accepts any collision box whose top sits within a hair of the feet and
     * overlaps the footprint horizontally. That covers full blocks, slabs, closed trapdoors, and the low tread of a
     * stair equally, which the feet-block-minus-one probe in {@link #hasSupportAt} misses when the feet Y is not a
     * whole number.
     */
    boolean isRestingOnSurface(double x, double feetY, double z, float width) {
        var half = width / 2.0d;
        var footMinX = x - half;
        var footMaxX = x + half;
        var footMinZ = z - half;
        var footMaxZ = z + half;
        var minX = (int) Math.floor(footMinX + COLLISION_EPSILON);
        var maxX = (int) Math.floor(footMaxX - COLLISION_EPSILON);
        var minZ = (int) Math.floor(footMinZ + COLLISION_EPSILON);
        var maxZ = (int) Math.floor(footMaxZ - COLLISION_EPSILON);
        var lowY = (int) Math.floor(feetY) - 1;
        var highY = (int) Math.floor(feetY);
        var cursor = new BlockPos.MutableBlockPos();

        for (var bx = minX; bx <= maxX; bx++) {
            for (var bz = minZ; bz <= maxZ; bz++) {
                for (var by = lowY; by <= highY; by++) {
                    cursor.set(bx, by, bz);

                    var state = level.getBlockState(cursor);

                    if (state.liquid()) {
                        continue;
                    }

                    var shape = state.getCollisionShape(level, cursor, CollisionContext.empty());

                    if (shape.isEmpty()) {
                        continue;
                    }

                    for (var box : shape.toAabbs()) {
                        var top = box.maxY + by;

                        if (top > feetY + SURFACE_CONTACT_TOLERANCE || top < feetY - SURFACE_CONTACT_TOLERANCE) {
                            continue;
                        }

                        if (
                            box.maxX + bx > footMinX && box.minX + bx < footMaxX
                                && box.maxZ + bz > footMinZ && box.minZ + bz < footMaxZ
                        ) {
                            return true;
                        }
                    }
                }
            }
        }

        return false;
    }

    /** Half the width (in blocks) of the body the search plans for in the middle of a block. */
    private static final double THIN_WALL_BODY_HALF = 0.3;

    /**
     * How near a block's edge (as a part of the block) a body's middle must be to be "on that side" of what is in it.
     */
    private static final double THIN_WALL_SIDE = 0.25;

    /**
     * 🚨 Nov 12 - A BODY AGAINST A FENCE IS ON ONE SIDE OF IT. [tester] "fences continue to be a foil to our girls,
     * mostly clump up". [log, 0.3.12w] a warrior outside a watchtower's railing, pressed to the fence, asked for a
     * route to the marine a block inside it and was given "reached (4 steps, 0 on walls)" - a WALK - again and again,
     * and pushed at the fence until it was judged stuck, let go, and came back to do it again; 20 of the session's 30
     * climb failures were this.
     * <p>
     * A fence, a wall, a pane or a bar stands in the MIDDLE of its block and leaves room either side of it. A body
     * pressed against one has its middle inside the fence's own block, so that block was where its search began - and a
     * search begins at the block, not at a side of it: every neighbour of the fence's block was one step away, the ones
     * beyond the fence included. The search could not tell it was planning a walk through the fence.
     * </p>
     * <p>
     * Where the middle of the body's block is taken up by what is in it, and the body is over by one edge, the search
     * now starts from the block on the body's side of it. From there the fence is what it is: something to go over,
     * round, or through.
     * </p>
     *
     * @param anchor the block the body's middle is in
     * @param x      the body's exact position
     * @param y      the body's exact feet height
     * @param z      the body's exact position
     * @return the block to start a search from: {@code anchor}, or the one beside it on the body's side
     */
    BlockPos cellOnBodySideOfThinWall(BlockPos anchor, double x, double y, double z) {
        // (review pass) A mob fences do not stop is not "on one side" of one: the fence's block is as good as any.
        if (config.getEvaluatorConfig().canWalkOverFences()) {
            return anchor;
        }

        // ⚠ (second review pass) This is asked about TARGETS too, and a target can be a place far off in a part of the
        // world that is not loaded (a hive to walk home to, a raid's destination). Reading a block there makes the
        // game load - or generate - that chunk on the spot, on the server thread. Nothing is read from an unloaded
        // chunk.
        if (!level.hasChunkAt(anchor)) {
            return anchor;
        }

        var state = level.getBlockState(anchor);

        if (state.isAir()) {
            return anchor;
        }

        var shape = state.getCollisionShape(level, anchor, CollisionContext.empty());

        if (shape.isEmpty() || net.minecraft.world.level.block.Block.isShapeFullBlock(shape)) {
            return anchor;
        }

        // ⚠ (review pass) Not a body standing ON what is in the block: on the low half of a stair the high half fills
        // the middle of the block just as a fence does, and every mob walking up a staircase would have had its
        // searches start a block behind it. Its feet are on that block; that block is where it is.
        if (restsOnBlockInOwnCell(x, y, z)) {
            return anchor;
        }

        // The planned-for body, in the middle of this block, from just above the feet up.
        var feet = Math.max(0.0, y - anchor.getY());
        var low = Math.min(feet + 0.1, 0.9);
        var middleTaken = false;

        for (var box : shape.toAabbs()) {
            if (
                box.maxY > low
                    // rising from where the body's feet are: a fence, a wall, a pane. Not a slab or a trapdoor over a
                    // small body that fits under it, nor the high half of a stair beside one standing on the floor.
                    && box.minY <= feet + 0.1
                    && box.minX < 0.5 + THIN_WALL_BODY_HALF
                    && box.maxX > 0.5 - THIN_WALL_BODY_HALF
                    && box.minZ < 0.5 + THIN_WALL_BODY_HALF
                    && box.maxZ > 0.5 - THIN_WALL_BODY_HALF
            ) {
                middleTaken = true;
                break;
            }
        }

        if (!middleTaken) {
            return anchor;
        }

        var localX = x - anchor.getX();
        var localZ = z - anchor.getZ();
        var sideX = localX < THIN_WALL_SIDE ? -1 : localX > 1.0 - THIN_WALL_SIDE ? 1 : 0;
        var sideZ = localZ < THIN_WALL_SIDE ? -1 : localZ > 1.0 - THIN_WALL_SIDE ? 1 : 0;

        if (sideX == 0 && sideZ == 0) {
            return anchor;
        }

        // The side it is furthest over toward first; the other (a corner) second.
        var xFirst = Math.abs(localX - 0.5) >= Math.abs(localZ - 0.5);

        for (var attempt = 0; attempt < 2; attempt++) {
            var alongX = attempt == 0 == xFirst;
            var dx = alongX ? sideX : 0;
            var dz = alongX ? 0 : sideZ;

            if (dx == 0 && dz == 0) {
                continue;
            }

            var beside = anchor.offset(dx, 0, dz);
            var room = new AABB(
                beside.getX() + 0.5 - THIN_WALL_BODY_HALF,
                anchor.getY() + low,
                beside.getZ() + 0.5 - THIN_WALL_BODY_HALF,
                beside.getX() + 0.5 + THIN_WALL_BODY_HALF,
                anchor.getY() + low + 0.8,
                beside.getZ() + 0.5 + THIN_WALL_BODY_HALF
            );

            if (level.noCollision(room)) {
                return beside;
            }
        }

        return anchor;
    }

    /** How close (in blocks) feet must be to a collision box's top to be standing on it. */
    private static final double RESTING_TOLERANCE = 0.02;

    /** How far (in blocks) outside a collision box, across, a body's middle may be and still be standing on it. */
    private static final double RESTING_OVERHANG = 0.3;

    /**
     * {@return whether feet at this exact position are resting on a block inside their own cell} - level with the top
     * of one of its collision boxes (a bottom slab, the low half of a stair, a campfire, a chest), or in a climbable (a
     * ladder, a vine, scaffolding). A body like that is not in mid-air, whatever is or is not under the cell.
     * <p>
     * Cheap for the usual case: feet at a whole-number height are on a full block's top or a cell's floor, never on
     * something inside the cell, and no block is read for them at all.
     * </p>
     */
    boolean restsOnBlockInOwnCell(double x, double y, double z) {
        var heightInCell = y - Math.floor(y);

        if (heightInCell < RESTING_TOLERANCE || heightInCell > 1.0 - RESTING_TOLERANCE) {
            return false;
        }

        var cursor = new BlockPos.MutableBlockPos((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        var state = level.getBlockState(cursor);

        if (state.liquid()) {
            return false;
        }

        if (state.is(BlockTags.CLIMBABLE)) {
            return true;
        }

        var shape = state.getCollisionShape(level, cursor, CollisionContext.empty());

        if (shape.isEmpty()) {
            return false;
        }

        var localX = x - cursor.getX();
        var localZ = z - cursor.getZ();

        for (var box : shape.toAabbs()) {
            if (
                Math.abs(box.maxY - heightInCell) <= RESTING_TOLERANCE
                    && localX >= box.minX - RESTING_OVERHANG
                    && localX <= box.maxX + RESTING_OVERHANG
                    && localZ >= box.minZ - RESTING_OVERHANG
                    && localZ <= box.maxZ + RESTING_OVERHANG
            ) {
                return true;
            }
        }

        return false;
    }

    boolean hasSupportAt(int x, double feetY, int z) {
        var supportY = (int) Math.floor(feetY) - 1;
        var cursor = new BlockPos.MutableBlockPos(x, supportY, z);
        var state = level.getBlockState(cursor);

        if (state.liquid()) {
            return false;
        }

        var shape = state.getCollisionShape(level, cursor, CollisionContext.empty());

        if (shape.isEmpty()) {
            return false;
        }

        var supportProbe = new AABB(
            x + COLLISION_EPSILON,
            feetY - COLLISION_EPSILON,
            z + COLLISION_EPSILON,
            x + 1.0d - COLLISION_EPSILON,
            feetY + COLLISION_EPSILON,
            z + 1.0d - COLLISION_EPSILON
        );

        for (var blockBox : shape.toAabbs()) {
            if (blockBox.move(cursor).intersects(supportProbe)) {
                return true;
            }
        }

        return false;
    }
}
