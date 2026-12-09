package com.blib.api.common.pathfinding.v1.movement;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.jetbrains.annotations.Nullable;

import com.blib.api.common.pathfinding.v1.navigator.PathNavigatorApi;
import com.blib.api.common.pathfinding.v1.node.PathNode;
import com.blib.api.common.tag.v1.BLibBlockTags;

/**
 * Moves a {@link PathSurfaceClimber} along the wall and ceiling parts of a planned route. The route gives cells; the
 * face held is probed from the real blocks each tick, with a penalty on sharp turns so the body does not flip at
 * corners. While attached, gravity is off and the mob is pulled toward the held face; a lost grip gets a short grace
 * period before gravity returns.
 */
public final class SurfaceClimbController {

    /**
     * Grip reach beyond the body box. Wider than the planner's (0.65, so that fences, gates and bars are in reach) on
     * purpose: the real body can sit a few tenths further from the face than the planner assumed, and equal reaches
     * would let the planner promise a grip the body then cannot find.
     */
    private static final double GRIP_REACH = 0.8;

    /** Turning the body more than 60 degrees costs this much extra distance. */
    private static final double GRIP_HYSTERESIS = 0.8;

    /**
     * Ceiling reach beyond the box top. Wider than the side reach: a flat body's live box (half its standing height)
     * can sit up to half a block lower than the whole-block flat box the planner placed against the ceiling.
     */
    private static final double CEILING_GRIP_REACH = 1.2;

    /**
     * Added to the score of a wall only reached round a corner of the body, in blocks of gap: more than the reach and
     * the turning penalty together, so any wall squarely beside the body wins.
     */
    private static final double CORNER_GRIP_PENALTY = 2.0;

    /** Ticks of grace after the grip is lost before gravity returns. */
    private static final int GRACE_TICKS = 4;

    /** Ticks after letting go before the mob may grab a wall again. */
    private static final int REATTACH_COOLDOWN_TICKS = 10;

    /** How long a mob nobody moves holds on before it gives up and drops: 30 seconds. */
    private static final int MAX_HOLD_TICKS = 600;

    /** Climb speed in blocks per tick per unit of (movement speed attribute x speed multiplier). */
    private static final double CLIMB_SPEED_SCALE = 0.45;

    /** Pull toward the held face while the body is not touching it, in blocks per tick. */
    private static final double ADHESION = 0.04;

    /** A body this close to its face counts as touching it. */
    private static final double ADHESION_GAP = 0.05;

    /** Nearer than this (in blocks) to where it last got to, the body has not got anywhere. */
    private static final double NO_PROGRESS_RADIUS = 0.5;

    /**
     * This long (in ticks) without getting anywhere, while being steered at a hold, counts as wedged: three seconds.
     */
    private static final int NO_PROGRESS_TICKS = 60;

    /**
     * {@return the height (of its feet) at which this body hangs from the ceiling in the cell whose middle this is}
     * Hard up under the lowest thing over that cell within its reach; NaN when there is nothing over it to hang from.
     * Never below the cell's own height: that is where the route has it, and the floor of what was checked clear.
     */
    private static double ceilingHangFeetY(Mob mob, SurfaceClimbState state, Vec3 cell) {
        var half = mob.getBbWidth() / 2.0 - 0.01;
        var height = state.isFlat() ? mob.getBbHeight() : Math.min(mob.getBbHeight(), flatBodyHeight(state));
        var above = new AABB(
            cell.x - half,
            cell.y + height * 0.5,
            cell.z - half,
            cell.x + half,
            cell.y + height + CEILING_HANG_SCAN,
            cell.z + half
        );
        var lowest = Double.MAX_VALUE;

        for (var shape : mob.level().getBlockCollisions(mob, above)) {
            for (var box : shape.toAabbs()) {
                if (box.intersects(above)) {
                    lowest = Math.min(lowest, box.minY);
                }
            }
        }

        if (lowest == Double.MAX_VALUE) {
            return Double.NaN;
        }

        return Math.max(cell.y, lowest - height - CEILING_HANG_GAP);
    }

    /** The height (in blocks) of a body lying flat, for one that has not lain flat yet and has not said otherwise. */
    private static final double FLAT_BODY_HEIGHT = 0.99;

    /** {@return how tall this mob's body is lying flat}: what its climbing settings say, or just under one block. */
    private static double flatBodyHeight(SurfaceClimbState state) {
        return state.flatBodyHeight > 0.0 ? state.flatBodyHeight : FLAT_BODY_HEIGHT;
    }

    /**
     * How far above a flat body's back (in blocks) a ceiling is looked for: as far as the planner counts one as held (a
     * block), and a hair. No further: where the route has a cell with no ceiling in reach - a hold on the side of
     * something hanging down - the body goes to that cell's own height, not up to a ceiling the route was avoiding.
     */
    private static final double CEILING_HANG_SCAN = 1.05;

    /** The gap (in blocks) kept between a hanging body and the ceiling over it. */
    private static final double CEILING_HANG_GAP = 0.02;

    /**
     * A held face within this (in blocks) of a block's edge is a wall on that edge; further in, a post in its middle.
     */
    private static final double BLOCK_EDGE_MARGIN = 0.2;

    /**
     * {@return how far (in blocks) the climbing body keeps from a wall on its block's edge}: half of what its width
     * leaves of the block or blocks it is planned in - 0.2 for the 0.6-wide climbing body, as the planner has it.
     */
    private static double wallStandoff(Mob mob) {
        var width = mob.getBbWidth();

        return Math.max(0.0, (Math.ceil(width - 1.0E-4) - width) / 2.0);
    }

    /** {@return whether the wall this grip holds stands on (or within a board's thickness of) the edge of its block} */
    private static boolean isFaceOnBlockEdge(Mob mob, Grip grip) {
        var body = mob.getBoundingBox();
        var up = grip.up();
        double face;

        if (Math.abs(up.x) > 0.5) {
            face = up.x > 0.0 ? body.minX - grip.distance() : body.maxX + grip.distance();
        } else {
            face = up.z > 0.0 ? body.minZ - grip.distance() : body.maxZ + grip.distance();
        }

        var inBlock = face - Math.floor(face);

        return inBlock < BLOCK_EDGE_MARGIN || inBlock > 1.0 - BLOCK_EDGE_MARGIN;
    }

    /** How long (in ticks) a wedged body heads straight for the next hold's middle: half a second. */
    private static final int UNWEDGE_STRAIGHT_TICKS = 10;

    /** A landing this far to one side of the body (in blocks) is a drop that needs a push across. */
    private static final double DROP_PUSH_MIN_ACROSS = 0.5;

    /** The furthest across (in blocks) a drop is pushed: further than this the route is not a step-off. */
    private static final double DROP_PUSH_MAX_ACROSS = 1.75;

    /** The hardest push across a drop is given, in blocks a tick. */
    private static final double DROP_PUSH_MAX = 0.45;

    /** Gives a body that has just let go the sideways speed that lands it on a landing off to one side. */
    private static void pushAcrossForDrop(Mob mob, Vec3 landing) {
        var dx = landing.x - mob.getX();
        var dz = landing.z - mob.getZ();
        var across = Math.sqrt(dx * dx + dz * dz);
        var fall = mob.getY() - landing.y;

        if (across < DROP_PUSH_MIN_ACROSS || across > DROP_PUSH_MAX_ACROSS || fall <= 0.0) {
            return;
        }

        // The fall's length in ticks under the game's gravity and drag; speed across decays by 0.91 a tick in the air.
        var ticks = 0;
        var fallen = 0.0;
        var speed = 0.0;

        while (fallen < fall && ticks < 60) {
            speed = (speed - 0.08) * 0.98;
            fallen -= speed;
            ticks++;
        }

        var push = Math.min(DROP_PUSH_MAX, across * 0.09 / (1.0 - Math.pow(0.91, Math.max(1, ticks))));
        var falling = mob.getDeltaMovement();
        mob.setDeltaMovement(dx / across * push, Math.min(falling.y, 0.0), dz / across * push);
        mob.hasImpulse = true;
    }

    /** A ground waypoint this far below the body means let go and drop. */
    private static final double LET_GO_DROP = 1.5;

    /** A floor this near under a body holding a wall (in blocks) is one it can simply step off onto. */
    private static final double STEP_OFF_FLOOR_REACH = 0.6;

    /**
     * A waypoint further than this off the held face (in blocks, along its normal) is a different cell - out round a
     * lip or in to a recess - and is moved to in full rather than slid to along the face. A hold on the same face sits
     * half a block off it at most (the cell centre), so anything past 0.75 is a step to another cell.
     */
    private static final double STEP_OFF_FACE = 0.75;

    /**
     * How close (in blocks) to the middle of a hold's block the body must be before stopping short of it off the face -
     * a little inside the route follower's own reach for a hold, so the follower always counts it as reached first.
     */
    private static final double HOLD_REACHED = 0.35;

    /** Moving less than this far (squared) in a tick while being driven counts as not moving. */
    private static final double WEDGED_MOVE_SQR = 0.0001;

    /** Driven ticks without moving before the body eases off the face. */
    private static final int WEDGED_TICKS = 8;

    /** How far it eases off the face, in blocks per tick: about a fifth of a block, once. */
    private static final double UNWEDGE_PUSH = 0.2;

    /** Eases off the same spot that did not free it before it plans a way round. */
    private static final int MAX_UNWEDGE_TRIES = 3;

    /** Stalls at the same spot (the second one after a re-plan round it) before it lets go. */
    private static final int MAX_STALLS = 2;

    /** Stalls at about the same spot within this many ticks count as one repeating attempt. */
    private static final long STALL_REPEAT_TICKS = 400L;

    /** How long a cell it could not get into stays out of its searches: ten seconds. */
    private static final int AVOID_CELL_TICKS = 200;

    /**
     * Hands a stall to the route: the waypoint it could not get to is left out of its searches for a while, and it
     * plans again from where it is. Does nothing unless climbToward just reported one.
     */
    private static boolean routeRoundStall(Mob mob, SurfaceClimbState state) {
        var stalled = state.stalledWaypoint;

        if (stalled == null) {
            return false;
        }

        state.stalledWaypoint = null;
        // And stop pushing at it while the new route is worked out (a few ticks, in the background): carrying on into
        // the same block would count the same stall again and let go before the way round ever arrived.
        state.handedOffWaypoint = stalled;
        state.handedOffTime = mob.level().getGameTime();
        state.coastWaypoint = null;

        if (mob instanceof com.blib.api.common.pathfinding.v1.navigator.PathNavigatorUser user) {
            var navigator = user.getPathNavigator();
            navigator.avoidCellFor(BlockPos.containing(stalled), AVOID_CELL_TICKS);
            navigator.requestReplan();
        }

        return true;
    }

    /** How long a climber holds still for the way round a stall before it may push at that waypoint again: 2 s. */
    private static final int HANDED_OFF_HOLD_TICKS = 40;

    /** {@return whether this waypoint is the one a stall was just handed to the route for - hold, do not push at it} */
    private static boolean isHandedOff(Mob mob, SurfaceClimbState state, Vec3 waypoint) {
        var handedOff = state.handedOffWaypoint;

        if (handedOff == null) {
            return false;
        }

        if (mob.level().getGameTime() - state.handedOffTime > HANDED_OFF_HOLD_TICKS) {
            state.handedOffWaypoint = null;
            return false;
        }

        return handedOff.distanceToSqr(waypoint) < 0.25;
    }

    /**
     * Ticks after a stalled climb before it may grab a wall again: two seconds, so it goes round rather than back up.
     */
    private static final int STALL_REATTACH_COOLDOWN_TICKS = 40;

    /**
     * The highest the top may be above the feet for the crest hop, in blocks. The hop is a jump (about 1.25 blocks of
     * lift), so until the top is this close the body keeps climbing instead of hopping short.
     */
    private static final double CREST_HOP_REACH = 1.1;

    /** The farthest the landing may be across from the body, in blocks: the far side of a one-block lip and a bit. */
    private static final double CREST_HOP_ACROSS = 1.75;

    /** The hop's lift, blocks per tick: a vanilla jump. */
    private static final double CREST_HOP_UP = 0.42;

    /** The push across onto the top, blocks per tick, held for the follow-through. */
    private static final double CREST_HOP_ACROSS_SPEED = 0.2;

    /** Ticks the push across is held: long enough to rise past the edge and land on top. */
    private static final int CREST_HOP_TICKS = 8;

    /** Crest hops at about the same spot within this many ticks count as one repeating, failing attempt. */
    private static final long CREST_HOP_REPEAT_TICKS = 200L;

    /** Repeated crest hops at one spot before it gives the climb up. */
    private static final int MAX_CREST_HOPS = 3;

    /** A mantle runs at this fraction of climb speed: it is the heavy, careful part. */
    private static final double MANTLE_SPEED_FACTOR = 0.6;

    /** A mantle that has not finished in this many ticks is abandoned and the mob drops. */
    private static final int MANTLE_TIMEOUT_TICKS = 100;

    /** The most extra ticks a long pull adds to a mantle's time limit: fifteen seconds. */
    private static final int MANTLE_TIMEOUT_MAX_EXTRA = 300;

    private static final Vec3 WORLD_UP = new Vec3(0.0, 1.0, 0.0);

    /**
     * Moves the mob along a climbing part of its route, if this tick's waypoint is one.
     * <p>
     * Called by {@link PathMovementController#follow} before anything else. Returns false - leaving the ordinary walk,
     * leap and swim movement to run - for every mob that is not a climber, or is not on a climb this tick.
     * </p>
     *
     * @param mob             the moving mob
     * @param navigator       its navigator
     * @param waypointCenter  the current waypoint's target point
     * @param speedMultiplier the speed the move action asked for
     * @return true when this tick's movement was handled here
     */
    public static boolean follow(PathfinderMob mob, PathNavigatorApi navigator, Vec3 waypointCenter, double speedMultiplier) {
        if (!(mob instanceof PathSurfaceClimber climber)) {
            return false;
        }

        var state = climber.blib$getSurfaceClimbState();
        var surfaceConfig = navigator.getRuntimeConfig().getConfig().getEvaluatorConfig().getSurfaceConfig();

        // Half way through a railing: nothing else moves it until it is out the other side (see tryPassRailing).
        if (state.railingPassTicks > 0) {
            return true;
        }

        if (!surfaceConfig.enabled() || !climber.blib$canClimbSurfacesNow() || mob.isPassenger()) {
            if (state.attached || state.isMantling()) {
                letGo(mob, state, false, "climbing no longer allowed");
            }

            return false;
        }

        var node = navigator.getState().getCurrentNode();
        var speed = climbSpeed(mob, climber, speedMultiplier);
        var evaluatorConfig = navigator.getRuntimeConfig().getConfig().getEvaluatorConfig();
        state.flatCapable = evaluatorConfig.getCrawlConfig().enabled();
        // A tall body's flat height is its own, which may be more than one block.
        state.flatBodyHeight = evaluatorConfig.getSurfaceConfig().flatHeight();

        if (node != null && node.isMantle()) {
            state.coastSpeed = speed;
            return driveMantle(mob, state, node, waypointCenter, speed);
        }

        state.completedMantleNode = null;

        // The mantle's landing was reached and the follower moved on.
        if (state.isMantling()) {
            state.endMantle();

            if (mob.onGround()) {
                letGo(mob, state, false, "mantle finished on the ground");
                return false;
            }
        }

        var surfaceWaypoint = node != null && node.isSurface();
        // Off the wall into a crawl-height opening: the body goes in flat and is crawling once inside.
        var intoCrawlSpace = node != null && !surfaceWaypoint && node.getPosture().isCrawling();

        if (!state.attached) {
            if (!surfaceWaypoint || state.reattachCooldown > 0 || mob.isUnderWater()) {
                return false;
            }

            var grip = probeGrip(mob, surfaceConfig.ceilings(), null);

            if (grip == null) {
                return false; // not at the wall yet: walk or swim to it the ordinary way
            }

            // Grab only what the climbing body can still reach. The wall is found from the body as it stands, and the
            // moment it
            // takes hold its box narrows to the climbing width, so each side draws back from the wall (a fifth of a
            // block for a
            // wide body). Grabbing at the far end of the reach would leave the wall out of reach a tick later and the
            // body would
            // fall after its grace. It walks that last step closer first.
            if (Math.abs(grip.up().y) < 0.5 && grip.distance() > GRIP_REACH - narrowingOnAttach(mob)) {
                return false;
            }

            attach(mob, state);
        }

        state.lastDriveGameTime = mob.level().getGameTime();
        state.holdTicks = 0;

        // The next step is on the far side of the wall it holds, over its top: vault it (see tryVaultOver). A railing
        // at the
        // top of its climb is passed straight through, before any hop over it is tried.
        if (!intoCrawlSpace && tryPassRailing(mob, state, waypointCenter, surfaceWaypoint)) {
            return true;
        }

        var beyondHeldWall = !intoCrawlSpace && isBeyondHeldWall(mob, state, waypointCenter);

        if (beyondHeldWall && tryVaultOver(mob, state, waypointCenter)) {
            return true;
        }

        // Ledge bridging: on jagged cliffs the route alternates wall, one-block ledge, wall. A ground step whose next
        // step is
        // back on the wall is a foothold, not the end of the climb, so it stays attached and steps across it instead of
        // letting go and re-grabbing a tick later. A floor far enough below to be a drop is never bridged: a body bound
        // for a
        // landing off to one side (see pushAcrossForDrop) would be walked out into the air.
        var bridging = !surfaceWaypoint
            && !intoCrawlSpace
            && waypointCenter.y >= mob.getY() - LET_GO_DROP
            && nextStepIsSurface(navigator);

        if (bridging && state.attached && state.bridgeLoggedNode != node && SurfaceClimbDebug.isEnabled()) {
            state.bridgeLoggedNode = node;
            SurfaceClimbDebug.log(mob, "stepping across a ledge without letting go");
        }

        if (!surfaceWaypoint && !bridging) {
            // Leaving the surface for the ground. Not a drop when the step below is on the far side of the wall it
            // holds: letting
            // go here would land it at the wall's foot on this side. (If the vault over was refused, stall handling
            // routes it.)
            var dropsBelow = waypointCenter.y < mob.getY() - LET_GO_DROP && !beyondHeldWall;

            // "On the ground" also means "a floor just under it": a body holding a wall a third of a block above the
            // floor it is
            // about to walk on is not standing by the game's reckoning, and would otherwise hop at a floor level with
            // its feet.
            var onFloor = mob.onGround()
                || !mob.level().noCollision(mob, mob.getBoundingBox().move(0.0, -STEP_OFF_FLOOR_REACH, 0.0));

            if (dropsBelow || (onFloor && waypointCenter.y <= mob.getY() + 0.6)) {
                letGo(
                    mob,
                    state,
                    intoCrawlSpace,
                    intoCrawlSpace
                        ? "into a crawl-height opening"
                        : dropsBelow ? "dropping to the route below" : "stepped off onto the ground"
                );

                // A drop whose landing is off to one side (stepping off a hold over a railing, see
                // UnifiedTerrainEvaluator.surfaceLetGoSideways): pushed across just far enough to come down on it. A
                // body in the air
                // steers too little to get there by itself, and straight down is the fence.
                if (dropsBelow && !intoCrawlSpace) {
                    pushAcrossForDrop(mob, waypointCenter);
                }

                return false;
            }

            // At the top: hop onto it.
            if (!intoCrawlSpace && tryCrestHop(mob, state, waypointCenter)) {
                return true;
            }
        }

        // The way round a stall is being worked out: hold on here rather than push at the same block again.
        if (isHandedOff(mob, state, waypointCenter)) {
            // Still holding something - a wall broken away meanwhile must not leave it hanging in the air.
            if (keepGrip(mob, state, probeGripEitherShape(mob, state, surfaceConfig.ceilings())) == null) {
                return false;
            }

            mob.setDeltaMovement(Vec3.ZERO);
            return true;
        }

        climbToward(mob, state, surfaceConfig.ceilings(), waypointCenter, speed, surfaceWaypoint, intoCrawlSpace);
        var handedOff = routeRoundStall(mob, state);

        // Only for a body still holding on: climbToward may have let go (a stall).
        if (state.attached && !handedOff) {
            state.coastWaypoint = waypointCenter;
            state.coastSpeed = speed;
            state.coastSurface = surfaceWaypoint;
            state.coastIntoCrawlSpace = intoCrawlSpace;
        }

        return true;
    }

    /**
     * The vault over: up, across the top of the wall being held, and down its far side (the planner's side is
     * UnifiedTerrainEvaluator.surfaceOverAndDown). Needs the top within {@value #VAULT_OVER_REACH} blocks and the far
     * side open to the landing; like the crest hop, three tries at one spot inside ten seconds gives that way up.
     *
     * @return true when it vaulted (or gave up), and this tick's movement is done
     */
    private static boolean tryVaultOver(Mob mob, SurfaceClimbState state, Vec3 landing) {
        var up = state.up;
        var dx = landing.x - mob.getX();
        var dz = landing.z - mob.getZ();
        var across = Math.sqrt(dx * dx + dz * dz);
        var level = mob.level();
        var body = bodyOnceLetGo(mob, up);
        var rise = -1.0;

        for (var lift = VAULT_OVER_STEP; lift <= VAULT_OVER_REACH + 1.0E-6; lift += VAULT_OVER_STEP) {
            var raised = body.move(0.0, lift, 0.0);

            if (!level.noCollision(mob, raised)) {
                return false; // no room to rise
            }

            if (isWayAcrossClear(mob, raised, dx, dz, across)) {
                rise = lift;
                break;
            }
        }

        if (rise < 0.0) {
            return false; // too high to hop
        }

        // The far side: room to stand at the landing, and open from there up to the height it comes over at. The
        // landing is the middle of its block; where the wall's own board takes up the near edge of that block the full
        // body only fits a little further in, so that is tried too.
        var standing = mob.getType().getDimensions().scale(mob.getScale()).makeBoundingBox(landing.add(0.0, 0.01, 0.0));
        var fall = Math.max(0.0, mob.getY() + rise - landing.y);
        Vec3 target = null;

        for (var further = 0.0; further <= VAULT_OVER_FURTHER + 1.0E-6; further += 0.1) {
            var shift = new Vec3(dx / across * further, 0.0, dz / across * further);

            if (level.noCollision(mob, standing.move(shift).expandTowards(0.0, fall, 0.0))) {
                target = landing.add(shift);
                break;
            }
        }

        if (target == null) {
            return false;
        }

        if (hopKeepsFailing(mob, state, landing, "vault over the wall to ")) {
            return true;
        }

        letGo(mob, state, false, "over the wall it was holding - vaulting it");
        mob.setDeltaMovement(dx / across * CREST_HOP_ACROSS_SPEED, hopLiftFor(rise), dz / across * CREST_HOP_ACROSS_SPEED);
        mob.hasImpulse = true;
        mob.fallDistance = 0.0f;
        state.crestHopTicks = VAULT_OVER_TICKS;
        state.crestHopLanding = target;

        return true;
    }

    /**
     * How much further in than the middle of its block (in blocks) a vault over may land, to clear the wall's board.
     */
    private static final double VAULT_OVER_FURTHER = 0.2;

    /**
     * {@return whether the next step lies beyond the wall this body is holding}: across it rather than along it, level
     * with the body or below, a hop away - and with something really in the way at the body's own height.
     */
    private static boolean isBeyondHeldWall(Mob mob, SurfaceClimbState state, Vec3 landing) {
        var up = state.up;

        if (!state.attached || Math.abs(up.y) > 0.5 || state.isFlat() || state.isMantling()) {
            return false;
        }

        if (landing.y > mob.getY() + VAULT_OVER_ABOVE) {
            return false; // above it: that is the ordinary hop onto a top
        }

        var dx = landing.x - mob.getX();
        var dz = landing.z - mob.getZ();
        var across = Math.sqrt(dx * dx + dz * dz);

        if (across < VAULT_OVER_MIN_ACROSS || across > VAULT_OVER_ACROSS) {
            return false;
        }

        if ((-up.x * dx - up.z * dz) / across < 0.6) {
            return false; // along the wall, or away from it
        }

        return !isWayAcrossClear(mob, bodyOnceLetGo(mob, up), dx, dz, across);
    }

    /**
     * {@return whether this block is a fence or a fence gate}: what a ThinBarrierPasser passes through. Not a wall -
     * see UnifiedTerrainEvaluator.isFenceOrGate.
     */
    private static boolean isFenceOrGate(net.minecraft.world.level.block.state.BlockState state) {
        var block = state.getBlock();

        return block instanceof net.minecraft.world.level.block.FenceBlock
            || block instanceof net.minecraft.world.level.block.FenceGateBlock;
    }

    /**
     * How far (in blocks) a body may be from where its pass through a railing last left it before the pass is given up:
     * more than its own movement can carry it in a tick, far less than any teleport.
     */
    private static final double RAILING_ABANDON_DISTANCE = 1.5;

    /** How far (in blocks) past its sides a mob that has run into something looks for a fence to break. */
    private static final double COLLIDED_BREAK_REACH = 0.1;

    /** The nearest and the furthest (in blocks across) the far side of a railing may be for the pass through it. */
    private static final double RAILING_MIN_ACROSS = 0.9;

    private static final double RAILING_MAX_ACROSS = 2.6;

    /** How far above or below the body's feet (in blocks) the far side may be and still be "level" with it. */
    private static final double RAILING_LEVEL = 0.6;

    /** The pace of the pass, in blocks a tick, and the fewest ticks it takes. */
    private static final double RAILING_SPEED = 0.2;

    private static final int RAILING_MIN_TICKS = 6;

    /**
     * Carries the body straight through a railing at the top of a climb, collision off, a fifth of a block a tick (the
     * planner's side is UnifiedTerrainEvaluator.surfaceThroughRailing). Rechecks the world first, since the route is a
     * few ticks old: still a thin barrier on an edge, with room to stand beyond.
     *
     * @return true when the pass began, and this tick's movement is done
     */
    private static boolean tryPassRailing(Mob mob, SurfaceClimbState state, Vec3 waypoint, boolean surfaceWaypoint) {
        var up = state.up;

        if (!state.attached || up == null || Math.abs(up.y) > 0.5 || state.isFlat() || state.isMantling() || mob.getBbWidth() > 1.0f) {
            return false;
        }

        // A mob fences do not stop at all (ThinBarrierPasser) needs no carrying: it walks.
        if (mob instanceof ThinBarrierPasser passer && passer.blib$passesThinBarriers()) {
            return false;
        }

        var dx = waypoint.x - mob.getX();
        var dz = waypoint.z - mob.getZ();
        var across = Math.sqrt(dx * dx + dz * dz);

        if (across < RAILING_MIN_ACROSS || across > RAILING_MAX_ACROSS) {
            return false;
        }

        if (surfaceWaypoint ? Math.abs(waypoint.y - mob.getY()) > RAILING_LEVEL : waypoint.y > mob.getY() + RAILING_LEVEL) {
            return false;
        }

        var stepX = Math.abs(dx) >= Math.abs(dz) ? (int) Math.signum(dx) : 0;
        var stepZ = stepX == 0 ? (int) Math.signum(dz) : 0;

        // Not only through the wall it is holding: the planner offers this move from any hold with a railing beside it,
        // and a
        // climber on one wall with a balcony railing at its elbow is holding the wall, not the railing. What matters is
        // that
        // the railing is between the body and the next step (checked below).
        var level = mob.level();

        // The railing's level is found from the body, not assumed: a body counted as arrived at its hold may be more
        // than
        // half a block off that hold's height, and a fence is a block and a half tall. So try the block the feet are
        // level
        // with, the one rounding puts them in, and the one just below whose top still stands above the feet.
        BlockPos far = null;
        BlockPos railing = null;
        net.minecraft.world.level.block.state.BlockState railingState = null;
        var levels = new int[] { Mth.floor(mob.getY() + 0.5), Mth.floor(mob.getY() + 0.01), Mth.floor(mob.getY() + 0.01) - 1 };

        for (var index = 0; index < levels.length && railing == null; index++) {
            if (index > 0 && (levels[index] == levels[0] || (index == 2 && levels[2] == levels[1]))) {
                continue;
            }

            var farAt = BlockPos.containing(waypoint.x, levels[index], waypoint.z);
            var candidate = farAt.offset(-stepX, 0, -stepZ);
            var candidateState = level.getBlockState(candidate);

            if (!com.blib.api.common.pathfinding.v1.evaluator.UnifiedTerrainEvaluator.isThinBarrier(candidateState)) {
                continue;
            }

            var shape = candidateState.getCollisionShape(level, candidate);

            if (shape.isEmpty() || candidate.getY() + shape.max(net.minecraft.core.Direction.Axis.Y) <= mob.getY()) {
                continue; // an open gate; or a barrier whose top is at or below the feet - nothing to pass
            }

            far = farAt;
            railing = candidate;
            railingState = candidateState;
        }

        if (railing == null) {
            return false;
        }

        // The body is on the near side of it.
        if ((railing.getX() + 0.5 - mob.getX()) * stepX + (railing.getZ() + 0.5 - mob.getZ()) * stepZ <= 0.0) {
            return false;
        }

        // On an edge: nothing under the space in front of the railing, or nothing under the space beyond it.
        var underNear = railing.offset(-stepX, -1, -stepZ);
        var underFar = far.below();

        if (
            !level.getBlockState(underNear).getCollisionShape(level, underNear).isEmpty()
                && !level.getBlockState(underFar).getCollisionShape(level, underFar).isEmpty()
        ) {
            return false;
        }

        // The far end: level with the body (a floor a little higher is risen onto; one below is fallen to after).
        var endY = surfaceWaypoint ? waypoint.y : waypoint.y > mob.getY() ? waypoint.y + 0.01 : mob.getY();
        var end = new Vec3(far.getX() + 0.5, endY, far.getZ() + 0.5);
        var standing = mob.getType().getDimensions().scale(mob.getScale()).makeBoundingBox(end).deflate(0.02, 0.0, 0.02);

        if (!level.noCollision(mob, standing)) {
            return false;
        }

        var ticks = Math.max(RAILING_MIN_TICKS, (int) Math.ceil(mob.position().distanceTo(end) / RAILING_SPEED));
        state.railingPassFrom = mob.position();
        state.railingPassTo = end;
        state.railingPassTicks = ticks;
        state.railingPassTotal = ticks;
        state.railingPassToHold = surfaceWaypoint;
        state.railingPassNoPhysicsBefore = mob.noPhysics;
        state.coastWaypoint = null;
        state.wedgedTicks = 0;
        state.noProgressTicks = 0;
        mob.noPhysics = true;
        mob.setDeltaMovement(Vec3.ZERO);
        SurfaceClimbDebug.log(
            mob,
            "through the railing at the top of its climb (" + railingState.getBlock().getName().getString() + " at "
                + railing.toShortString() + ")"
        );

        return true;
    }

    /** Moves a body one tick further through a railing, and ends the pass when it is out the other side. */
    private static void continueRailingPass(Mob mob, SurfaceClimbState state) {
        var from = state.railingPassFrom;
        var to = state.railingPassTo;

        if (from == null || to == null || state.railingPassTotal <= 0 || mob.isDeadOrDying() || mob.isPassenger()) {
            endRailingPass(mob, state);
            return;
        }

        // Moved by something else: let it go. This puts the body at a computed spot outright each tick, so anything
        // else that
        // moves the mob meanwhile (a teleport, a command, a portal) would be undone. If the body is not near where the
        // pass
        // last left it, the pass is over and the body stays where it is.
        var doneBefore = (double) (state.railingPassTotal - state.railingPassTicks) / state.railingPassTotal;

        if (mob.position().distanceToSqr(from.lerp(to, doneBefore)) > RAILING_ABANDON_DISTANCE * RAILING_ABANDON_DISTANCE) {
            endRailingPass(mob, state);
            return;
        }

        state.railingPassTicks--;
        var done = (double) (state.railingPassTotal - state.railingPassTicks) / state.railingPassTotal;
        var position = from.lerp(to, done);
        mob.setPos(position.x, position.y, position.z);
        mob.setDeltaMovement(Vec3.ZERO);
        mob.fallDistance = 0.0f;
        state.lastDriveGameTime = mob.level().getGameTime();
        state.holdTicks = 0;
        state.graceTicks = GRACE_TICKS;

        // What it passes through, it breaks - where it may (see the method).
        breakBarriersInBody(mob, 0.0);

        if (state.railingPassTicks <= 0) {
            endRailingPass(mob, state);
        }
    }

    /**
     * Breaks fences and fence gates the body is inside, with normal drops, unless mobGriefing is off, the chunk is a
     * claim that forbids mob griefing, or PathBlockBreakingConfig.canBreak refuses. Unbroken ones are still passed.
     *
     * @param reach how far (in blocks) past the body's sides to look as well; 0 for the body alone
     */
    private static void breakBarriersInBody(Mob mob, double reach) {
        if (
            !(mob.level() instanceof net.minecraft.server.level.ServerLevel level)
                || !level.getGameRules().getBoolean(net.minecraft.world.level.GameRules.RULE_MOBGRIEFING)
                || !(mob instanceof com.blib.api.common.pathfinding.v1.navigator.PathNavigatorUser user)
        ) {
            return;
        }

        var breaking = user.getPathNavigator().getRuntimeConfig().getConfig().getEvaluatorConfig().getBlockBreakingConfig();
        var body = mob.getBoundingBox().inflate(reach, 0.0, reach);
        var minX = Mth.floor(body.minX + 1.0E-4);
        var minY = Mth.floor(body.minY + 1.0E-4);
        var minZ = Mth.floor(body.minZ + 1.0E-4);
        var maxX = Mth.floor(body.maxX - 1.0E-4);
        var maxY = Mth.floor(body.maxY - 1.0E-4);
        var maxZ = Mth.floor(body.maxZ - 1.0E-4);
        var cursor = new BlockPos.MutableBlockPos();

        // One row lower as well: a fence stands half a block taller than its own block.
        for (var x = minX; x <= maxX; x++) {
            for (var y = minY - 1; y <= maxY; y++) {
                for (var z = minZ; z <= maxZ; z++) {
                    cursor.set(x, y, z);
                    var blockState = level.getBlockState(cursor);

                    if (blockState.isAir()) {
                        continue;
                    }

                    // Fences and fence gates only, also for a body carried through a railing. A railing can be a wall
                    // block, a pane or
                    // bars (other mods build base walls, glass and bars from these): passed at the top of a climb,
                    // never broken.
                    if (!isFenceOrGate(blockState)) {
                        continue;
                    }

                    var inside = false;

                    // Its shape as it is for everyone else (no collision context: this mob may have none with it).
                    for (var box : blockState.getCollisionShape(level, cursor).toAabbs()) {
                        if (box.move(cursor).intersects(body)) {
                            inside = true;
                            break;
                        }
                    }

                    if (
                        !inside
                            || !breaking.canBreak(level, cursor, blockState)
                            || !com.blib.internal.common.territory.BLibTerritoryManager.INSTANCE.allowMobGriefingAt(
                                level,
                                new net.minecraft.world.level.ChunkPos(cursor)
                            )
                    ) {
                        continue;
                    }

                    // Broken as a player's hand would break it, drops and all.
                    level.destroyBlock(cursor.immutable(), true, mob);
                }
            }
        }
    }

    /** Puts the body's collision back and hands it on: to the floor it has come out over, or to the hold it now has. */
    private static void endRailingPass(Mob mob, SurfaceClimbState state) {
        var toHold = state.railingPassToHold;
        mob.noPhysics = state.railingPassNoPhysicsBefore;
        state.railingPassTicks = 0;
        state.railingPassTotal = 0;
        state.railingPassFrom = null;
        state.railingPassTo = null;

        if (!toHold && state.attached) {
            letGo(mob, state, false, "through the railing - onto the floor beyond it");
        }
    }

    /**
     * {@return how far (in blocks) each side of this body draws back when it takes hold and narrows to its climbing
     * width}, and a little over - by the rule its dimensions follow (UnifiedTerrainEvaluator.CLIMB_BODY_WIDTH for a
     * body no wider than SLIM_CLIMB_MAX_WIDTH; wider bodies keep their width).
     */
    private static double narrowingOnAttach(Mob mob) {
        var full = mob.getBbWidth();
        var climbing = full <= com.blib.api.common.pathfinding.v1.evaluator.UnifiedTerrainEvaluator.SLIM_CLIMB_MAX_WIDTH
            ? Math.min(full, com.blib.api.common.pathfinding.v1.evaluator.UnifiedTerrainEvaluator.CLIMB_BODY_WIDTH)
            : full;

        return Math.max(0.0, (full - climbing) / 2.0) + 0.02;
    }

    /** {@return the body's full-size box as it will be the moment it lets go of the wall it holds} */
    private static AABB bodyOnceLetGo(Mob mob, Vec3 up) {
        var fullBody = mob.getType().getDimensions().scale(mob.getScale());
        var gained = Math.max(0.0, (fullBody.width() - mob.getBbWidth()) / 2.0);

        return fullBody
            .makeBoundingBox(mob.position())
            .move(new Vec3(up.x, 0.0, up.z).normalize().scale(gained + 0.01))
            .deflate(0.02, 0.0, 0.02);
    }

    /**
     * {@return whether this box can travel this far across with nothing in its way} - tried at steps shorter than the
     * box is wide, so nothing thin between them is missed.
     */
    private static boolean isWayAcrossClear(Mob mob, AABB body, double dx, double dz, double across) {
        var steps = Math.max(2, (int) Math.ceil(across / VAULT_OVER_SAMPLE));

        for (var step = 1; step <= steps; step++) {
            var part = (double) step / steps;

            if (!mob.level().noCollision(mob, body.move(dx * part, 0.0, dz * part))) {
                return false;
            }
        }

        return true;
    }

    /** A step this far above the feet or more is a top to hop onto, not a wall to vault. */
    private static final double VAULT_OVER_ABOVE = 0.3;

    /** The furthest (across, in blocks) a vault over carries: over a block with a fence in it, to the one beyond. */
    private static final double VAULT_OVER_ACROSS = 2.6;

    /** How far apart (in blocks) the way across is tried: under the width of the narrowest body. */
    private static final double VAULT_OVER_SAMPLE = 0.5;

    /** Nearer than this (across, in blocks) the step is not on the far side of anything. */
    private static final double VAULT_OVER_MIN_ACROSS = 0.5;

    /**
     * The highest (in blocks above the feet) a wall's top may be for the vault over.
     * <p>
     * A fence is a block and a half tall. A body that slid down to the foot of a fence (standing on the rim of the
     * floor the fence stands on) needs this much to vault it again; the hop itself carries two blocks.
     * </p>
     */
    private static final double VAULT_OVER_REACH = 1.75;

    /** How finely (in blocks) the height of the wall's top is looked for. */
    private static final double VAULT_OVER_STEP = 0.25;

    /**
     * Ticks the push across is held on a vault over: longer than the hop's - it waits to clear the top, then crosses.
     */
    private static final int VAULT_OVER_TICKS = 18;

    /** Two hops aimed within this (in blocks) of each other are at the same top. */
    private static final double SAME_LANDING = 0.75;

    /**
     * Counts a hop or a vault toward this landing, and gives this way up when it is the third inside ten seconds: the
     * landing is left out of its routes for a while and the climb is let go.
     *
     * @return true when it gave up (the body has let go)
     */
    private static boolean hopKeepsFailing(Mob mob, SurfaceClimbState state, Vec3 landing, String what) {
        var now = mob.level().getGameTime();
        var here = mob.position();
        // Count hops aimed at the same landing, not hops started near the last one: on a staircase of ledges each hop
        // succeeds, and the next step's hop a block and a half on must not count as the same hop failing again.
        state.crestHopRepeats = state.lastCrestHopLanding != null
            && now - state.lastCrestHopTime <= CREST_HOP_REPEAT_TICKS
            && state.lastCrestHopLanding.distanceToSqr(landing) < SAME_LANDING * SAME_LANDING
                ? state.crestHopRepeats + 1
                : 1;
        state.lastCrestHopPosition = here;
        state.lastCrestHopLanding = landing;
        state.lastCrestHopTime = now;

        if (state.crestHopRepeats < MAX_CREST_HOPS) {
            return false;
        }

        state.crestHopRepeats = 0;

        // Leave that landing out of its next routes for a while, so it looks for another way over instead of coming
        // straight back to the same failing spot.
        if (mob instanceof com.blib.api.common.pathfinding.v1.navigator.PathNavigatorUser user) {
            user.getPathNavigator().avoidCellFor(BlockPos.containing(landing), AVOID_CELL_TICKS);
            user.getPathNavigator().requestReplan();
        }

        SurfaceClimbDebug.report(
            mob,
            "climb failed: " + what + describePoint(landing) + " failed " + MAX_CREST_HOPS + " times - giving this climb up"
        );
        letGo(mob, state, false, "the hop onto the top keeps failing here - giving this climb up");
        state.reattachCooldown = STALL_REATTACH_COOLDOWN_TICKS;

        return true;
    }

    /**
     * The crest hop: with the top within a jump and room to stand, let go and jump onto it with a push held for a few
     * ticks. Crawling over the edge with gravity off never lands. Three misses at one spot inside ten seconds give up.
     *
     * @return true when it hopped (or gave up), and this tick's movement is done
     */
    private static boolean tryCrestHop(Mob mob, SurfaceClimbState state, Vec3 landing) {
        var rise = landing.y - mob.getY();

        if (rise < -0.25 || rise > CREST_HOP_REACH) {
            return false;
        }

        var dx = landing.x - mob.getX();
        var dz = landing.z - mob.getZ();
        var across = Math.sqrt(dx * dx + dz * dz);

        if (across > CREST_HOP_ACROSS) {
            return false;
        }

        // Room on top for the whole standing body, not the narrow climbing one, or the hop lands in the underside of
        // whatever
        // is over the top.
        var standing = mob.getType().getDimensions().scale(mob.getScale()).makeBoundingBox(landing.add(0.0, 0.01, 0.0));

        if (!mob.level().noCollision(mob, standing)) {
            return false;
        }

        // And nothing thin standing between here and there at that height: a trapdoor or a pane on the edge of the top
        // is a
        // wall the hop only bounces off. Checked halfway back along the way it travels (a hair narrower across, so a
        // taller
        // board beside the gap it is aiming for does not count).
        var back = Math.abs(dx) >= Math.abs(dz) ? new Vec3(-dx * 0.5, 0.0, 0.0) : new Vec3(0.0, 0.0, -dz * 0.5);
        var alongX = Math.abs(dx) >= Math.abs(dz);

        if (!mob.level().noCollision(mob, standing.move(back).deflate(alongX ? 0.0 : 0.1, 0.0, alongX ? 0.1 : 0.0))) {
            return false;
        }

        // Needs open air straight up as high as the hop goes, tested with the full standing body (a hair narrower,
        // moved
        // off the face) since that is what jumps; under a ledge the route goes out round the edge first.
        var fullBody = mob.getType().getDimensions().scale(mob.getScale());
        var gained = Math.max(0.0, (fullBody.width() - mob.getBbWidth()) / 2.0);
        var away = new Vec3(state.up.x, 0.0, state.up.z);
        var widened = fullBody.makeBoundingBox(mob.position());

        if (away.lengthSqr() > 1.0E-4) {
            widened = widened.move(away.normalize().scale(gained + 0.01));
        }

        var column = widened.deflate(0.02, 0.0, 0.02).expandTowards(0.0, Math.max(0.0, rise) + CREST_HOP_CLEARANCE, 0.0);

        if (!mob.level().noCollision(mob, column)) {
            return false;
        }

        if (hopKeepsFailing(mob, state, landing, "hop onto the top at ")) {
            return true;
        }

        letGo(mob, state, false, "reached the top - hopping onto it");

        var push = across < 1.0E-3 ? Vec3.ZERO : new Vec3(dx / across, 0.0, dz / across).scale(CREST_HOP_ACROSS_SPEED);
        mob.setDeltaMovement(push.x, hopLiftFor(rise), push.z);
        mob.hasImpulse = true;
        mob.fallDistance = 0.0f;
        state.crestHopTicks = CREST_HOP_TICKS;
        state.crestHopLanding = landing;

        return true;
    }

    /**
     * {@return the lift that carries the feet {@value #CREST_HOP_CLEARANCE} of a block above the top} Simulated with
     * the game's own jump physics (gravity 0.08 a tick, then 2% drag), so the hop is exactly as high as it needs to be:
     * from a vanilla jump (0.42) for a top level with the feet up to at most {@value #CREST_HOP_MAX_UP}. Never short,
     * and never a launch over the far side of a narrow top.
     *
     * @param rise how far the top is above the feet, in blocks
     */
    static double hopLiftFor(double rise) {
        var needed = Math.max(0.0, rise) + CREST_HOP_CLEARANCE;

        for (var lift = CREST_HOP_UP; lift < CREST_HOP_MAX_UP; lift += 0.01) {
            var height = 0.0;
            var velocity = lift;

            while (velocity > 0.0) {
                height += velocity;
                velocity = (velocity - 0.08) * 0.98;
            }

            if (height >= needed) {
                return lift;
            }
        }

        return CREST_HOP_MAX_UP;
    }

    /** How far above the top the feet should rise on the hop, in blocks. */
    private static final double CREST_HOP_CLEARANCE = 0.3;

    /** The most lift a crest hop is ever given, blocks per tick. */
    private static final double CREST_HOP_MAX_UP = 0.6;

    /** Keeps the crest hop's push across going while the body rises past the edge, then stops at the landing. */
    private static void continueCrestHop(Mob mob, SurfaceClimbState state) {
        state.crestHopTicks--;
        var landing = state.crestHopLanding;

        if (landing == null || mob.onGround() && mob.getY() >= landing.y - 0.25) {
            state.crestHopTicks = 0;
            state.crestHopLanding = null;
            return;
        }

        var dx = landing.x - mob.getX();
        var dz = landing.z - mob.getZ();
        var across = Math.sqrt(dx * dx + dz * dz);

        // Arrived over the landing: stop pushing, so it does not run off the far side of a narrow top.
        if (across < 0.2) {
            state.crestHopTicks = 0;
            state.crestHopLanding = null;
            mob.setDeltaMovement(0.0, mob.getDeltaMovement().y, 0.0);
            return;
        }

        var speed = Math.min(CREST_HOP_ACROSS_SPEED, across);
        mob.setDeltaMovement(dx / across * speed, mob.getDeltaMovement().y, dz / across * speed);
        mob.fallDistance = 0.0f;
    }

    /**
     * Carries a mantle on between the ticks its route drives it, as {@link #coast} does a climb; some move actions do
     * not drive every tick, and one undriven tick would drop the body off the lip it is halfway over. Uses the mantle's
     * own phases and its own timeout.
     *
     * @return true when it was moved
     */
    private static boolean continueMantle(Mob mob, SurfaceClimbState state) {
        // A mantle once begun is finished, even if the route stopped being driven (the chase gave up a target or is
        // waiting
        // for a new route). A body half way over a lip has one sensible thing to do: get onto the ledge. The mantle's
        // own time
        // limit ends one that cannot finish.
        if (
            !(mob instanceof PathfinderMob pathfinder)
                || state.mantleNode == null
                || state.mantleLanding == null
                || state.coastSpeed <= 0.0 // never driven at a speed: nothing to carry on at
        ) {
            return false;
        }

        // driveMantle stamps this tick as driven; keep the last real drive.
        var lastDrive = state.lastDriveGameTime;
        var moved = driveMantle(pathfinder, state, state.mantleNode, state.mantleLanding, state.coastSpeed);
        state.lastDriveGameTime = lastDrive;

        // Finished (it let go standing on top) or timed out: either way, nothing more to do this tick.
        return moved || !state.attached;
    }

    /** Ticks after its route last drove it that a climber keeps moving toward that waypoint on its own: two seconds. */
    private static final int COAST_TICKS = 40;

    /** A hold this close (across the face) counts as reached while coasting. */
    private static final double COAST_ARRIVED = 0.2;

    /**
     * Keeps a climber moving between the ticks its route is driven. A walking mob never notices an undriven tick:
     * vanilla MoveControl keeps walking it to the last wanted position. A climber would just hang there, and a wander
     * drives its route only about once a second, a chase not at all while a background search runs. So it keeps
     * climbing toward the waypoint it was last given while its route is still live, as a walker keeps walking.
     *
     * @return true when it was moved
     */
    private static boolean coast(Mob mob, SurfaceClimbState state) {
        var waypoint = state.coastWaypoint;

        if (
            waypoint == null
                || mob.level().getGameTime() - state.lastDriveGameTime > COAST_TICKS
                || !(mob instanceof com.blib.api.common.pathfinding.v1.navigator.PathNavigatorUser user)
                || !(user.getPathNavigator().getState().isNavigating() || user.getPathNavigator().getState().isPathPending())
        ) {
            state.coastWaypoint = null;
            return false;
        }

        // Over the top and standing: a walk now, as follow() would have let it go.
        if (!state.coastSurface && mob.onGround() && waypoint.y <= mob.getY() + 0.6) {
            letGo(mob, state, state.coastIntoCrawlSpace, "stepped off onto the ground");
            return true;
        }

        var offset = waypoint.subtract(mob.position());

        if (state.coastSurface && Math.abs(offset.dot(state.up)) <= STEP_OFF_FACE) {
            offset = offset.subtract(state.up.scale(offset.dot(state.up)));
        }

        if (offset.length() < COAST_ARRIVED || isHandedOff(mob, state, waypoint)) {
            state.coastWaypoint = null;
            return false;
        }

        climbToward(
            mob,
            state,
            state.ceilingsAllowed,
            waypoint,
            state.coastSpeed,
            state.coastSurface,
            state.coastIntoCrawlSpace
        );
        routeRoundStall(mob, state);

        return true;
    }

    /**
     * Once per tick, after the mob has moved, for every {@link PathSurfaceClimber} - from BLib's own LivingEntity hook.
     * Holds a mob nobody moved this tick, lets go when the grip, the rules or the situation say so, and reports the
     * landing after a drop.
     *
     * @param mob the climbing mob
     */
    public static void entityTick(Mob mob) {
        if (!(mob instanceof PathSurfaceClimber climber)) {
            return;
        }

        var state = climber.blib$getSurfaceClimbState();

        if (mob.level().isClientSide()) {
            state.clientTick();
            return;
        }

        // The eased body placement (SurfaceClimbState.easeOrientation): the server's limb hitboxes use it too.
        state.easeOrientation();

        if (state.reattachCooldown > 0) {
            state.reattachCooldown--;
        }

        if (state.droppingFromClimb && (mob.onGround() || mob.isInWater())) {
            state.droppingFromClimb = false;
            state.landedFromClimb = mob.onGround();
            replanAfterVault(mob, state);
        }

        // A mob that fences do not stop breaks the ones its body is in (see breakBarriersInBody), every other tick.
        // Only a
        // live mob with its AI on that moves the ordinary way: not a corpse, not a display mob, and not one travelling
        // through
        // the ground with its collision off (it would take out every fence along a line it is not really walking).
        if (
            (mob.tickCount & 1) == 0
                && mob.isAlive()
                && !mob.isNoAi()
                && !mob.noPhysics
                && mob instanceof ThinBarrierPasser passer
                && passer.blib$passesThinBarriers()
        ) {
            // Brought up short against something: reach a little past the body as well. A fence from another mod can
            // supply its
            // own collision, which the pass-through cannot see; the planner would still route this mob across it.
            breakBarriersInBody(mob, mob.horizontalCollision ? COLLIDED_BREAK_REACH : 0.0);
        }

        // A pass through a railing runs to its end here, a step a tick, whether or not anything drives the route.
        if (state.railingPassTicks > 0) {
            continueRailingPass(mob, state);
            return;
        }

        // The crest hop's follow-through: keep carrying the body onto the top while it rises past the edge.
        if (state.crestHopTicks > 0) {
            continueCrestHop(mob, state);
        }

        // The lip vault's swing out and up.
        if (state.vaultTicks > 0) {
            continueVault(mob, state);
        }

        if (!state.attached) {
            return;
        }

        if (
            !climber.blib$canClimbSurfacesNow()
                || mob.isPassenger()
                || mob.isDeadOrDying()
                || mob.isNoAi()
                || mob.isUnderWater()
        ) {
            letGo(mob, state, false, "can no longer climb (permission, ridden, dead, no AI or under water)");
            return;
        }

        // Moved along its route this tick: nothing to do.
        if (state.lastDriveGameTime == mob.level().getGameTime()) {
            return;
        }

        // A mantle missed by its route for a tick or two is carried on from where it is, as a climb is (coast); one
        // left with
        // no live route is abandoned.
        if (state.isMantling()) {
            if (continueMantle(mob, state)) {
                state.holdTicks = 0;
                return;
            }

            state.endMantle();
            letGo(mob, state, false, "mantle abandoned - nothing driving it");
            return;
        }

        // Not driven this tick, but its route is still live: keep going the way it was going.
        if (coast(mob, state)) {
            state.holdTicks = 0;
            return;
        }

        // Nobody is moving it (an attack from the wall, a pause between plans): hold on where it is.
        state.holdTicks++;

        // /blib debug climbing: say why nothing is moving it, when it starts and once a second after.
        if (SurfaceClimbDebug.isEnabled() && (state.holdTicks == 1 || state.holdTicks % 20 == 0)) {
            SurfaceClimbDebug.log(
                mob,
                "holding still (" + state.holdTicks + " ticks), nothing moving it: " + SurfaceClimbDebug.describeActivity(mob)
            );
        }

        if (state.holdTicks > Math.min(MAX_HOLD_TICKS, climber.blib$surfaceHoldLimitTicks())) {
            letGo(mob, state, false, "held still too long (" + state.holdTicks + " ticks) with nothing moving it");
            return;
        }

        var grip = keepGrip(mob, state, probeGripEitherShape(mob, state, state.ceilingsAllowed));

        if (grip == null) {
            return;
        }

        applyShape(mob, state, state.flatCapable && grip.up().y < -0.5, grip.up().y < -0.5);

        var motion = Vec3.ZERO;

        if (grip.distance() > ADHESION_GAP) {
            motion = grip.up().scale(-Math.min(ADHESION, grip.distance()));
        }

        mob.setDeltaMovement(motion);
        mob.fallDistance = 0.0f;
        state.setOrientationSynced(grip.up(), tangentForward(mob, grip.up(), Vec3.ZERO), grip.distance());
    }

    /**
     * Lets go of the surface (or does nothing if not holding one) - the hook for knockback, capture, or anything else
     * that should make a climber fall.
     *
     * @param mob the climbing mob
     */
    /**
     * The no-gravity flag to save for this mob. Climbing turns gravity off while it holds a wall and the hold is not
     * saved, so saving the live flag left a mob that relogged mid-climb floating for good. A held mob saves the flag it
     * had before it took hold.
     *
     * @param mob the mob being saved
     * @return the flag to write
     */
    public static boolean noGravityToSave(Mob mob) {
        if (mob instanceof PathSurfaceClimber climber) {
            var state = climber.blib$getSurfaceClimbState();

            if (state.attached || state.isMantling()) {
                return state.noGravityBeforeAttach;
            }
        }

        return mob.isNoGravity();
    }

    public static void detach(Mob mob) {
        if (mob instanceof PathSurfaceClimber climber) {
            var state = climber.blib$getSurfaceClimbState();

            if (state.attached || state.isMantling()) {
                state.endMantle();
                letGo(mob, state, false, "knocked or pulled off (detach)");
            }
        }
    }

    // ---------------------------------------------------------------- moving

    private static void climbToward(
        Mob mob,
        SurfaceClimbState state,
        boolean ceilings,
        Vec3 waypoint,
        double speed,
        boolean surfaceWaypoint,
        boolean intoCrawlSpace
    ) {
        state.ceilingsAllowed = ceilings;
        var found = probeGripEitherShape(mob, state, ceilings);
        var grip = keepGrip(mob, state, found);

        if (grip == null) {
            return;
        }

        var offset = waypoint.subtract(mob.position());

        // Rise clear of a low step or sill before crossing, up to LEDGE_MAX_LIFT, only while something blocks the way
        // across; otherwise the body creeps to just below the edge. Holds under a lintel or into a crawl space are
        // approached level instead, never risen into.
        var sidewaysHold = surfaceWaypoint && Math.abs(offset.y) < LEDGE_SIDEWAYS;
        var lowEntry = intoCrawlSpace
            || (surfaceWaypoint
                && ceilings
                && state.flatCapable
                && offset.lengthSqr() < FLAT_HOLD_LOOKAHEAD * FLAT_HOLD_LOOKAHEAD
                && !uprightFitsAt(mob, waypoint));
        var levelFirst = false;
        var levelDrop = offset.y;

        // Up first for a hold that is up and across, over a ledge. A wide body's next hold can sit with a block under
        // one
        // corner and still be a hold rather than a floor, so the step rules above don't cover it, and steering straight
        // at it
        // creeps to a hair below the block's top. Where the way across is blocked at this height and open at the
        // hold's, it
        // rises to the hold's height first (a hair over), then crosses.
        var upAndAcross = surfaceWaypoint && !sidewaysHold && !lowEntry && offset.y > 0.0 && offset.y <= UP_AND_ACROSS_REACH;

        if ((!surfaceWaypoint && offset.y > -LEDGE_MAX_LIFT) || sidewaysHold || upAndAcross || (lowEntry && offset.y > -1.0)) {
            var across = Math.sqrt(offset.x * offset.x + offset.z * offset.z);

            if (across > LEDGE_OVER) {
                var ahead = new Vec3(offset.x, 0.0, offset.z).scale(LEDGE_PROBE / across);
                var box = lowEntry ? flatBoxAtFeet(mob) : mob.getBoundingBox();

                if (!mob.level().noCollision(mob, box.move(ahead))) {
                    // Always a hair above the hold's own height: level with a block's top to the last digit, a body is
                    // still caught on
                    // it, and would then be risen clear by the rule below into the lintel it just came down from,
                    // forever.
                    // Coming down level is for holds only; a step onto a floor keeps the rise-clear rule.
                    var level = upAndAcross ? offset.y + UP_AND_ACROSS_CLEARANCE : offset.y + LOW_ENTRY_CLEARANCE;

                    if (
                        (lowEntry
                            ? Math.abs(level) > LEVEL_FIRST_TOLERANCE
                            : upAndAcross || (surfaceWaypoint && level < -LEVEL_FIRST_TOLERANCE))
                            && grip.up().y > -0.5
                            // ...and it can actually get to that height from where it is (nothing under or over it).
                            && mob.level().noCollision(mob, box.move(0.0, level, 0.0))
                            && mob.level().noCollision(mob, box.move(ahead.x, level, ahead.z))
                    ) {
                        levelFirst = true;
                        levelDrop = level;

                        // Risen level with the ledge's top, the face it was holding is under its feet and nothing is
                        // beside it for the block
                        // or so it now crosses, so it gets a longer grace. Only while it really holds something:
                        // topping up the grace every
                        // tick for a body already riding it out would mean it never lets go.
                        if (upAndAcross && found != null) {
                            state.graceTicks = Math.max(state.graceTicks, UP_AND_ACROSS_GRACE_TICKS);
                        }
                    } else if (!lowEntry && ((!surfaceWaypoint && offset.y > -LEDGE_MAX_LIFT) || sidewaysHold)) {
                        var highest = sidewaysHold ? LEDGE_SIDEWAYS : LEDGE_MAX_LIFT;
                        var lifted = Math.max(offset.y + LEDGE_CLEARANCE, Math.min(LEDGE_CLEARANCE, offset.y + highest));
                        offset = new Vec3(offset.x, lifted, offset.z);
                    }
                }
            }
        }

        // Lie flat to get under a ledge. Under a ledge the route's hold is a ceiling hold, hung flat. Lying flat only
        // when the
        // ceiling is the nearest grip never happens while the body is pressed to a wall, so it would push its head into
        // the
        // ledge. It also lies flat when the hold it is heading for is above it with no room for the upright body to
        // rise to
        // it, and when the hold itself has no room for an upright body, whichever way it lies.
        var needsFlat = surfaceWaypoint
            && ceilings
            && ((offset.y > 0.25 && !uprightFitsRising(mob, Math.min(offset.y, 1.0)))
                || (offset.lengthSqr() < FLAT_HOLD_LOOKAHEAD * FLAT_HOLD_LOOKAHEAD && !uprightFitsAt(mob, waypoint)));

        applyShape(mob, state, state.flatCapable && (intoCrawlSpace || grip.up().y < -0.5 || needsFlat), grip.up().y < -0.5);

        // Above a lintel (see the step rules above): straight down to the hold's height, then across.
        if (levelFirst) {
            offset = new Vec3(0.0, levelDrop, 0.0);
        }

        var awayFromFace = offset.dot(grip.up());

        // Stepping out around a lip. Toward a hold on the same face, the waypoint's offset off the face is ignored (the
        // waypoint is a cell centre, the body belongs against the wall). But a step out from the face is the only way
        // round a
        // slab or stair jutting from the wall overhead, so a waypoint a cell or more off the face (out, or in to a
        // recess) is
        // moved to in full, without the pull, until the body is in that cell and grips what it finds there.
        var leavingFace = Math.abs(awayFromFace) > STEP_OFF_FACE;

        // Just wedged: for a few ticks it heads straight for the middle of the next hold (see the wedge below).
        if (state.straightTicks > 0) {
            state.straightTicks--;
            leavingFace = true;
        }

        // Never leave the wall for a hold that is not the next one. Route steps are neighbours: the next hold is a
        // block
        // away, a block and a half round a corner. One further off means the route and the body are out of step, and
        // stepping
        // off the face toward it is stepping into the air. It holds where it is and asks for a route from here instead.
        if (leavingFace && surfaceWaypoint && offset.lengthSqr() > NEXT_HOLD_REACH * NEXT_HOLD_REACH) {
            var now = mob.level().getGameTime();

            if (now - state.lastOutOfStepReplanTime >= OUT_OF_STEP_REPLAN_TICKS) {
                state.lastOutOfStepReplanTime = now;
                SurfaceClimbDebug.log(
                    mob,
                    "next hold is " + String.format(java.util.Locale.ROOT, "%.1f", offset.length())
                        + " blocks off - route out of step with the body, holding and re-planning"
                );

                if (mob instanceof com.blib.api.common.pathfinding.v1.navigator.PathNavigatorUser user) {
                    user.getPathNavigator().requestReplan();
                }
            }

            mob.setDeltaMovement(Vec3.ZERO);
            return;
        }

        // Hanging from a ceiling, steer to the hang height of the cell being entered and nothing else moves it
        // vertically;
        // otherwise the body bobs too high to pass under a lower roof without counting as stuck.
        var ceilingSteered = false;
        var hangLift = 0.0;

        if (surfaceWaypoint && grip.up().y < -0.5) {
            var hangY = ceilingHangFeetY(mob, state, waypoint);
            var feetY = Double.isNaN(hangY) ? waypoint.y : hangY;
            offset = new Vec3(offset.x, feetY - mob.getY(), offset.z);
            ceilingSteered = true;
            hangLift = feetY - waypoint.y;
        } else if (surfaceWaypoint && !leavingFace) {
            var across = offset.subtract(grip.up().scale(awayFromFace));

            // Not arrived until the route says so. The follower measures to the middle of the hold's block; a hold
            // right beside
            // the body across the face but off it by more than that would leave only the across-the-face part of the
            // move, which
            // is nothing. With nothing left across the face, it moves the rest of the way off the face toward the
            // hold's middle
            // until the follower counts it.
            if (across.length() < COAST_ARRIVED && offset.length() > HOLD_REACHED) {
                leavingFace = true;
            } else {
                offset = across;
            }
        }

        // Lip vault: head against a ledge's underside with a clearable lip and open air beyond, swing out and up in one
        // move.
        // Deeper roofs are left to the route; for a body that can lie flat this is only the fallback when it wedges.
        // The route measures "reached" from where it has the hold; under a ceiling the body hangs above that.
        if (mob instanceof com.blib.api.common.pathfinding.v1.navigator.PathNavigatorUser user) {
            user.getPathNavigator().setSurfaceHangLift(hangLift);
        }

        if (!(needsFlat && state.flatCapable) && tryVault(mob, state, grip, offset)) {
            return;
        }

        var distance = offset.length();
        var motion = distance < 1.0E-4 ? Vec3.ZERO : offset.scale(Math.min(speed, distance) / distance);

        // Under a ceiling, up-and-down and across are steered separately, each at its own pace: a body that has to
        // come down a block to pass under a lower roof does it straight away, not as the small upright part of a
        // mostly-sideways move it cannot make yet.
        if (ceilingSteered) {
            var across = Math.sqrt(offset.x * offset.x + offset.z * offset.z);
            var pace = across < 1.0E-4 ? 0.0 : Math.min(speed, across) / across;
            motion = new Vec3(offset.x * pace, Math.max(-speed, Math.min(speed, offset.y)), offset.z * pace);
        }

        // Unwedging. A body asked to move that has not moved for a while is caught on an edge (the corner of a lip, a
        // slab's
        // rim, the top of a pillar). Pressed into the face it can only push harder into the same corner, so it eases a
        // little
        // off the face for a tick, which frees the box, and carries on.
        var here = mob.position();
        var stillHere = state.lastClimbPosition != null && state.lastClimbPosition.distanceToSqr(here) < WEDGED_MOVE_SQR;
        state.wedgedTicks = distance > COAST_ARRIVED && stillHere ? state.wedgedTicks + 1 : 0;
        state.lastClimbPosition = here;

        // Stuck also means "has not got anywhere": NO_PROGRESS_TICKS of being steered at a hold without leaving half a
        // block
        // of the same spot. A body shuffling back and forth never trips the not-moving check above, so this is counted
        // as the
        // same thing and handled the same way.
        if (state.progressAnchor == null || state.progressAnchor.distanceToSqr(here) > NO_PROGRESS_RADIUS * NO_PROGRESS_RADIUS) {
            state.progressAnchor = here;
            state.noProgressTicks = 0;
        } else if (distance > HOLD_REACHED && ++state.noProgressTicks >= NO_PROGRESS_TICKS) {
            state.noProgressTicks = 0;
            state.wedgedTicks = WEDGED_TICKS;
        }

        if (state.wedgedTicks >= WEDGED_TICKS) {
            state.wedgedTicks = 0;

            // Wedged with its head against a lip it could vault: vault, whatever the route had in mind.
            if (tryVault(mob, state, grip, waypoint.subtract(here))) {
                return;
            }

            state.unwedgeTries = state.unwedgePosition != null && state.unwedgePosition.distanceToSqr(here) < 1.0
                ? state.unwedgeTries + 1
                : 1;
            state.unwedgePosition = here;

            // The stall backstop: three eases off the same spot that did not free it end the push. It plans a way round
            // (below), and lets go only if that fails too, instead of grinding at one edge forever.
            if (state.unwedgeTries >= MAX_UNWEDGE_TRIES) {
                state.unwedgeTries = 0;
                state.unwedgePosition = null;

                // Go round it first, let go only if that fails too. The waypoint it cannot reach is left out of its
                // searches for
                // AVOID_CELL_TICKS and it plans again from where it hangs, so the new route goes round the block. Only
                // a second stall
                // at the same spot (no way round found) makes it let go.
                var now = mob.level().getGameTime();
                state.stallRepeats = state.lastStallPosition != null
                    && now - state.lastStallTime <= STALL_REPEAT_TICKS
                    && state.lastStallPosition.distanceToSqr(here) < 2.0 * 2.0
                        ? state.stallRepeats + 1
                        : 1;
                state.lastStallPosition = here;
                state.lastStallTime = now;

                if (state.stallRepeats >= MAX_STALLS) {
                    state.stallRepeats = 0;
                    SurfaceClimbDebug.report(
                        mob,
                        "climb failed: stuck short of " + describePoint(waypoint) + " twice, even on a new route - letting go"
                            + " (holding " + describeFace(grip.up()) + ")"
                    );
                    letGo(mob, state, false, "stalled at the same spot even on a new route - letting go");
                    state.reattachCooldown = STALL_REATTACH_COOLDOWN_TICKS;
                    return;
                }

                state.stalledWaypoint = waypoint;
                SurfaceClimbDebug.report(
                    mob,
                    "climb blocked short of " + describePoint(waypoint) + (surfaceWaypoint ? " (a hold)" : " (ground)")
                        + " - routing round it (holding " + describeFace(grip.up()) + ")"
                );

                if (SurfaceClimbDebug.isEnabled()) {
                    SurfaceClimbDebug.log(
                        mob,
                        "blocked short of " + BlockPos.containing(waypoint).toShortString() + " - finding a way round it"
                    );
                }

                mob.setDeltaMovement(Vec3.ZERO);
                return;
            }

            motion = motion.add(grip.up().scale(UNWEDGE_PUSH));

            // Then straight for the hold, not along the face. A body drawn in against a thin board in the middle of its
            // block (a
            // fence gate) sits further in than its route ran, under whatever is above; a one-tick ease off the face is
            // undone by
            // the pull before the next try. For the next half second it steers at the hold's middle itself.
            state.straightTicks = UNWEDGE_STRAIGHT_TICKS;

            if (SurfaceClimbDebug.isEnabled()) {
                SurfaceClimbDebug.log(
                    mob,
                    "wedged on an edge - easing off the face to get past it (heading for "
                        + String.format("%.1f,%.1f,%.1f", waypoint.x, waypoint.y, waypoint.z)
                        + (surfaceWaypoint ? " on a wall" : " on the ground")
                        + ", holding " + describeFace(grip.up()) + ")"
                );
            }
        } else if (
            grip.distance() > ADHESION_GAP
                && !leavingFace
                && !ceilingSteered
                // Only a face on the edge of its block: a wall, a slab's side, a trapdoor board. A fence, gate or bar
                // stands in the
                // middle of the next block, and closing up to it drags the body out of the column its route was planned
                // in, under
                // whatever juts out above. (A ceiling is always closed up to: nothing is beside the body to be dragged
                // under.)
                && (grip.up().y < -0.5 || isFaceOnBlockEdge(mob, grip))
        ) {
            // A wall is closed up to the distance the route keeps from it, not to the touch. The planner checks the
            // climbing body
            // 0.6 wide in the middle of its block, so 0.2 clear of a wall on the block's edge; pressed flat to the wall
            // the body
            // would run into an open trapdoor standing proud of that wall where the route had it passing clear. (It is
            // still
            // drawn against the wall: the pose places the model by the gap.) A ceiling is closed up to the touch.
            var standoff = grip.up().y < -0.5 ? 0.0 : wallStandoff(mob);
            var excess = grip.distance() - standoff;

            if (excess > ADHESION_GAP) {
                motion = motion.add(grip.up().scale(-Math.min(ADHESION, excess)));
            }
        }

        mob.setDeltaMovement(motion);
        mob.fallDistance = 0.0f;
        faceAlong(mob, motion, grip.up());
        state.setOrientationSynced(grip.up(), tangentForward(mob, grip.up(), motion), grip.distance());
    }

    private static boolean driveMantle(PathfinderMob mob, SurfaceClimbState state, PathNode node, Vec3 landing, double speed) {
        // Already vaulted onto this lip: walk the last bit to the waypoint the ordinary way until the follower moves
        // on.
        if (state.completedMantleNode == node) {
            return false;
        }

        if (state.mantleNode != node) {
            if (!state.attached) {
                attach(mob, state);
            }

            state.beginMantle(node, new Vec3(node.getMantleHangX(), node.getMantleHangY(), node.getMantleHangZ()), landing);
            SurfaceClimbDebug.log(mob, "mantling over a lip toward " + node.getX() + "," + node.getY() + "," + node.getZ());
        }

        state.lastDriveGameTime = mob.level().getGameTime();
        state.holdTicks = 0;

        // The time a mantle gets grows with how far it has to pull: a tall body's pull past a lip alone can take the
        // whole
        // base limit at mantling pace. The limit is the base time plus the time the pull itself needs.
        var mantleLimit = MANTLE_TIMEOUT_TICKS;

        if (state.mantleHang != null && state.mantleLanding != null) {
            var pull = Math.abs(state.mantleLanding.y - state.mantleHang.y)
                + horizontalDistance(state.mantleHang, state.mantleLanding);
            mantleLimit += (int) Math.min(MANTLE_TIMEOUT_MAX_EXTRA, Math.ceil(pull / Math.max(0.01, speed * MANTLE_SPEED_FACTOR)));
        }

        if (++state.mantleTicks > mantleLimit) {
            SurfaceClimbDebug.log(mob, "mantle timed out after " + mantleLimit + " ticks");
            SurfaceClimbDebug.report(
                mob,
                "climb failed: mantle onto " + describePoint(state.mantleLanding) + " timed out in phase " + state.mantlePhase
            );

            // And leave that landing out of its next routes for a while, so it looks for another way over (a different
            // lip, the
            // crawl under, a hop) instead of planning the same mantle again from the same hold.
            if (mob instanceof com.blib.api.common.pathfinding.v1.navigator.PathNavigatorUser user) {
                user.getPathNavigator().avoidCellFor(BlockPos.containing(state.mantleLanding), AVOID_CELL_TICKS);
                user.getPathNavigator().requestReplan();
            }
            state.endMantle();
            letGo(mob, state, false, "let go");
            return false;
        }

        var feet = mob.position();
        Vec3 target;

        switch (state.mantlePhase) {
            case SurfaceClimbState.MANTLE_GRAB -> {
                target = state.mantleHang;

                if (feet.distanceTo(target) < 0.25) {
                    nextMantlePhase(state, SurfaceClimbState.MANTLE_PULL, feet, pullTarget(state));
                    target = pullTarget(state);
                }
            }
            case SurfaceClimbState.MANTLE_PULL -> {
                target = pullTarget(state);

                if (feet.y >= target.y - 0.05) {
                    nextMantlePhase(state, SurfaceClimbState.MANTLE_VAULT, feet, state.mantleLanding);
                    target = state.mantleLanding;
                } else if (horizontalDistance(feet, state.mantleHang) > MANTLE_PULL_ALIGN) {
                    // Square up under the clear column before rising. The grab hands over within a quarter of a block
                    // of the hang point;
                    // with half a body either side that can leave its edge a few hundredths inside the lip's column,
                    // and the rise then
                    // catches the lip's edge and goes nowhere. The rise starts once it is centred in the clear column.
                    target = new Vec3(state.mantleHang.x, feet.y, state.mantleHang.z);
                }
            }
            default -> {
                target = state.mantleLanding;

                if (mob.onGround() && feet.y >= state.mantleLanding.y - 0.1) {
                    // Standing on top: the vault is done. The follower advances off this waypoint on its own.
                    state.completedMantleNode = node;
                    letGo(mob, state, false, "mantle complete");
                    return false;
                }
            }
        }

        var offset = target.subtract(feet);
        var distance = offset.length();
        var mantleSpeed = speed * MANTLE_SPEED_FACTOR;
        var motion = distance < 1.0E-4 ? Vec3.ZERO : offset.scale(Math.min(mantleSpeed, distance) / distance);

        mob.setNoGravity(true);
        mob.setDeltaMovement(motion);
        mob.fallDistance = 0.0f;

        var progress = (float) Mth.clamp(1.0 - distance / state.mantlePhaseStartDistance, 0.0, 1.0);
        state.setMantleSynced(state.mantlePhase, progress);

        var away = new Vec3(feet.x - state.mantleHang.x, 0.0, feet.z - state.mantleHang.z);
        var faceUp = away.lengthSqr() > 1.0E-4 ? away.normalize() : state.up;
        faceAlong(mob, new Vec3(state.mantleLanding.x - feet.x, 0.0, state.mantleLanding.z - feet.z), faceUp);
        state.setOrientationSynced(faceUp, tangentForward(mob, faceUp, motion), 0.0);

        return true;
    }

    /** How close (across, in blocks) to the middle of the hang column the body is squared up before it rises. */
    private static final double MANTLE_PULL_ALIGN = 0.05;

    private static double horizontalDistance(Vec3 a, Vec3 b) {
        var dx = a.x - b.x;
        var dz = a.z - b.z;

        return Math.sqrt(dx * dx + dz * dz);
    }

    private static Vec3 pullTarget(SurfaceClimbState state) {
        return new Vec3(state.mantleHang.x, state.mantleLanding.y + 0.05, state.mantleHang.z);
    }

    private static void nextMantlePhase(SurfaceClimbState state, int phase, Vec3 feet, Vec3 target) {
        state.mantlePhase = phase;
        state.mantlePhaseStartDistance = Math.max(0.25, feet.distanceTo(target));
        state.setMantleSynced(phase, 0.0f);
    }

    /**
     * Keeps the grip, or rides out the grace period when it is gone - a seam, a corner, the top edge of a wall - on the
     * face held last. {@return the grip to move by, or null when the grace ran out and the mob let go}
     */
    private static @Nullable Grip keepGrip(Mob mob, SurfaceClimbState state, @Nullable Grip grip) {
        if (grip != null) {
            state.graceTicks = GRACE_TICKS;
            mob.setNoGravity(true);
            return grip;
        }

        if (--state.graceTicks > 0) {
            mob.setNoGravity(true);
            mob.fallDistance = 0.0f;
            return new Grip(state.up, 0.0);
        }

        // A grip lost in the middle of a climb is reported with the blocks round it, like every other climb failure, so
        // the
        // log shows what the wall looked like there.
        var heading = state.coastWaypoint;
        SurfaceClimbDebug.report(
            mob,
            "climb failed: lost its grip (no wall or ceiling in reach), body "
                + String.format(java.util.Locale.ROOT, "%.2f wide %.2f tall", mob.getBbWidth(), mob.getBbHeight())
                + (heading == null ? "" : ", heading for " + describePoint(heading))
        );
        letGo(mob, state, false, "lost its grip (no wall or ceiling in reach)");
        return null;
    }

    private static void attach(Mob mob, SurfaceClimbState state) {
        if (!state.attached) {
            state.noGravityBeforeAttach = mob.isNoGravity();

            if (SurfaceClimbDebug.isEnabled()) {
                SurfaceClimbDebug.log(mob, "grabbed the " + (state.up != null && state.up.y < -0.5 ? "ceiling" : "wall"));
            }
        }

        var wasAttached = state.attached;
        state.attached = true;
        state.graceTicks = GRACE_TICKS;
        state.holdTicks = 0;
        state.droppingFromClimb = false;
        mob.setNoGravity(true);
        mob.fallDistance = 0.0f;
        state.setAttachedSynced(true);

        // The live box narrows to the climbing width as it takes hold (the mob's getDefaultDimensions reads
        // isAttached), the
        // width the planner checked every climbing cell with. Narrowing never pushes into a block.
        if (!wasAttached) {
            mob.refreshDimensions();
            replanAfterVault(mob, state);
        }
    }

    private static void letGo(Mob mob, SurfaceClimbState state, boolean intoCrawlSpace, String reason) {
        var wasAttached = state.attached;
        var heldUp = state.up;
        state.coastWaypoint = null;
        state.lastClimbPosition = null;
        state.wedgedTicks = 0;
        state.straightTicks = 0;
        state.progressAnchor = null;
        state.noProgressTicks = 0;
        state.shapeChangeTicks = 0;

        if (mob instanceof com.blib.api.common.pathfinding.v1.navigator.PathNavigatorUser user) {
            user.getPathNavigator().setSurfaceHangLift(0.0);
        }

        if ((wasAttached || state.isMantling()) && SurfaceClimbDebug.isEnabled()) {
            SurfaceClimbDebug.log(mob, "let go: " + reason + (mob.onGround() ? " (on the ground)" : " (in the air)"));
        }

        if (wasAttached) {
            mob.setNoGravity(state.noGravityBeforeAttach);
            // The cooldown is only for a body that lets go in the air, so it cannot re-grab the wall it is falling
            // past. One that
            // stepped off onto a floor or ledge may take the next wall at once.
            state.reattachCooldown = mob.onGround() ? 0 : REATTACH_COOLDOWN_TICKS;
            state.droppingFromClimb = !mob.onGround();
        }

        state.attached = false;
        state.graceTicks = 0;
        state.holdTicks = 0;
        state.setAttachedSynced(false);
        state.setFlatSynced(false);
        state.resetOrientationSynced();

        if (state.mantlePhase != SurfaceClimbState.MANTLE_NONE) {
            state.endMantle();
        }

        if (wasAttached) {
            // The mob first (it may start its crawl for a low opening), then the box: refreshing first would grow the
            // body to
            // full standing height inside a crawl-height hole, and the vanilla un-stick would shove it out.
            if (mob instanceof PathSurfaceClimber climber) {
                climber.blib$onSurfaceLetGo(intoCrawlSpace);
            }

            makeRoomToWiden(mob, heldUp);
            mob.refreshDimensions();
        }
    }

    /**
     * Letting go must not grow the body into the wall. A climber holds on with a narrow body pressed to the face;
     * letting go gives back its full width, and grown in place its wall side would end up inside the block (a body
     * already overlapping a block is not stopped by it, so the hop over the top goes straight through). Before it
     * widens, the body is moved off the face by exactly the width it gains on that side, if there is room; only then
     * does it grow.
     *
     * @param mob    the mob letting go
     * @param heldUp the face it was holding's outward direction
     */
    private static void makeRoomToWiden(Mob mob, @Nullable Vec3 heldUp) {
        if (heldUp == null) {
            return;
        }

        var full = mob.getDimensions(mob.getPose());
        var grown = full.makeBoundingBox(mob.position());

        if (mob.level().noCollision(mob, grown)) {
            return; // room to grow where it is
        }

        var away = new Vec3(heldUp.x, 0.0, heldUp.z);

        if (away.lengthSqr() < 1.0E-4) {
            return; // a ceiling: it drops from it; growing taller is the vanilla un-stick's job
        }

        var shift = away.normalize().scale(Math.max(0.0, (full.width() - mob.getBbWidth()) / 2.0) + 0.01);

        if (mob.level().noCollision(mob, grown.move(shift))) {
            mob.setPos(mob.position().add(shift));
        }
    }

    /**
     * Lies the body flat or stands it back up. Standing up waits until the standing box fits, so the body is never
     * pushed into a block. A body grabbing a ceiling flattens from its back so it stays against the ceiling.
     *
     * @param hanging whether it is holding a ceiling
     */
    private static void applyShape(Mob mob, SurfaceClimbState state, boolean flat, boolean hanging) {
        if (flat == state.isFlat()) {
            state.shapeChangeTicks = 0;
            return;
        }

        // No flickering between shapes. In an inside corner under a ledge the nearest grip can alternate between wall
        // and
        // ledge tick by tick, and every shape change resizes the live box and nudges the body, so it would shudder on
        // the
        // spot. A shape change needs the grip to ask for it SHAPE_CHANGE_TICKS running.
        if (++state.shapeChangeTicks < SHAPE_CHANGE_TICKS) {
            return;
        }

        if (!flat) {
            // The fit test is a collision query: while it keeps failing (still in a tight spot), retry every 4 ticks
            // rather than every tick.
            if ((mob.tickCount & 3) != 0) {
                return;
            }

            var standing = mob.getType().getDimensions().scale(mob.getScale()).makeBoundingBox(mob.position());

            if (!mob.level().noCollision(mob, standing)) {
                return;
            }
        }

        var top = mob.getBoundingBox().maxY;
        state.shapeChangeTicks = 0;
        state.setFlatSynced(flat);
        mob.refreshDimensions();

        if (flat && hanging) {
            var raised = top - mob.getBbHeight() - mob.getY();

            if (raised > 0.0 && mob.level().noCollision(mob, mob.getBoundingBox().move(0.0, raised, 0.0))) {
                mob.setPos(mob.getX(), mob.getY() + raised, mob.getZ());
            }
        }
    }

    /**
     * The grip, for the body as it is - or, for a flat body that finds nothing to hold, for the same body stood
     * upright.
     * <p>
     * Coming out from under a ledge, the hold past the ledge's edge is its outer face, at the height of an upright
     * body's shoulders: above a flat body entirely. A flat body with nothing to hold stands up, if it has the room, and
     * looks again, instead of dropping where the route had a good hold.
     * </p>
     */
    private static @Nullable Grip probeGripEitherShape(Mob mob, SurfaceClimbState state, boolean ceilings) {
        var grip = probeGrip(mob, ceilings, state.up);

        if (grip != null || !state.isFlat() || !uprightFitsRising(mob, 0.0)) {
            return grip;
        }

        state.shapeChangeTicks = 0;
        state.setFlatSynced(false);
        mob.refreshDimensions();

        return probeGrip(mob, ceilings, state.up);
    }

    /**
     * The farthest (in blocks) the next hold of a route in step with the body can be. A step is a block, a block and a
     * half on the diagonal, and the body may be most of a block from the hold it last counted as reached.
     */
    private static final double NEXT_HOLD_REACH = 2.5;

    /** The least ticks between two re-plans asked for because the route is out of step with the body. */
    private static final long OUT_OF_STEP_REPLAN_TICKS = 20L;

    /** How far above a step's top (in blocks) the body aims while it is still beside the step, to rise clear of it. */
    private static final double LEDGE_CLEARANCE = 0.15;

    /**
     * The most (in blocks) the body rises above where the route put a step, to get over what is actually in its way.
     */
    private static final double LEDGE_MAX_LIFT = 0.65;

    /**
     * A hold this near the body's own height is a step sideways; and the most it rises to get over a sill on the way.
     */
    private static final double LEDGE_SIDEWAYS = 0.35;

    /** Nearer than this (across, in blocks) to a step's middle, the body is over it and settles onto it. */
    private static final double LEDGE_OVER = 0.3;

    /** How far ahead (across, in blocks) the body looks for a step's side in its way. */
    private static final double LEDGE_PROBE = 0.2;

    /** How near (in blocks) a hold must be before its shape decides the body's: the next hold, not one far along. */
    private static final double FLAT_HOLD_LOOKAHEAD = 1.6;

    /** The furthest up (in blocks) a hold may be for the body to rise level with it before crossing to it. */
    private static final double UP_AND_ACROSS_REACH = 1.25;

    /** Ticks a body that has risen over a ledge's top may cross with nothing beside it to hold: one second. */
    private static final int UP_AND_ACROSS_GRACE_TICKS = 20;

    /** How far above such a hold's height (in blocks) the body rises before it crosses: clear of the ledge's top. */
    private static final double UP_AND_ACROSS_CLEARANCE = 0.01;

    /** A body nearer than this (in blocks) to the height of the hold it is passing under is level with it. */
    private static final double LEVEL_FIRST_TOLERANCE = 0.002;

    /**
     * How far above a low hold's floor (in blocks) a flat body is levelled to go in: clear of the floor, and still
     * clear of the lintel a block above it (a flat body is 0.99 tall).
     */
    private static final double LOW_ENTRY_CLEARANCE = 0.004;

    /** {@return the box this body has lying flat with its feet where they are} */
    private static AABB flatBoxAtFeet(Mob mob) {
        var half = mob.getBbWidth() / 2.0;

        return new AABB(
            mob.getX() - half,
            mob.getY(),
            mob.getZ() - half,
            mob.getX() + half,
            mob.getY()
                + Math.min(
                    mob.getBbHeight(),
                    mob instanceof PathSurfaceClimber climber
                        ? flatBodyHeight(climber.blib$getSurfaceClimbState())
                        : FLAT_BODY_HEIGHT
                ),
            mob.getZ() + half
        );
    }

    /** {@return whether the body, standing upright at its current width, has room with its feet at this point} */
    private static boolean uprightFitsAt(Mob mob, Vec3 feet) {
        var half = mob.getBbWidth() / 2.0 - 0.01;
        var height = mob.getType().getDimensions().height() * mob.getScale();

        return mob.level()
            .noCollision(
                mob,
                new AABB(feet.x - half, feet.y + 0.01, feet.z - half, feet.x + half, feet.y + height, feet.z + half)
            );
    }

    /**
     * {@return whether the body, standing upright at its current width, has room where it is and for a rise of this
     * much} False under a ledge, where only the flat body can go up.
     */
    private static boolean uprightFitsRising(Mob mob, double rise) {
        var half = mob.getBbWidth() / 2.0 - 0.01;
        var height = mob.getType().getDimensions().height() * mob.getScale();
        var upright = new AABB(
            mob.getX() - half,
            mob.getY(),
            mob.getZ() - half,
            mob.getX() + half,
            mob.getY() + height + rise,
            mob.getZ() + half
        );

        return mob.level().noCollision(mob, upright);
    }

    /** Ticks the vault's outward swing is held. */
    private static final int VAULT_TICKS = 4;

    /** The vault's lift, blocks per tick. */
    private static final double VAULT_UP = 0.5;

    /** The vault's swing out from the wall, blocks per tick. */
    private static final double VAULT_OUT = 0.3;

    /** The thickest lip a vault goes round, in blocks: anything deeper is a roof, left to the route. */
    private static final int VAULT_MAX_LIP = 2;

    /** Vaults at about the same spot within this many ticks count as one repeating attempt. */
    private static final long VAULT_REPEAT_TICKS = 200L;

    /** Vaults in a row at one spot before the lip is left to the route. */
    private static final int MAX_VAULTS = 3;

    /**
     * {@return true when it vaulted (this tick's movement is done)} See the note in climbToward. Only from a wall hold,
     * only when the route wants the body up (the waypoint at least half a block above), only when the head is already
     * against something, only for a lip at most {@value #VAULT_MAX_LIP} blocks thick, and only when the swing out and
     * up is open air all the way.
     */
    private static boolean tryVault(Mob mob, SurfaceClimbState state, Grip grip, Vec3 offset) {
        var up = grip.up();

        if (Math.abs(up.y) > 0.5 || offset.y < 0.5 || state.isMantling()) {
            return false;
        }

        var level = mob.level();
        var body = mob.getBoundingBox();
        var headBand = new AABB(body.minX + 0.01, body.maxY, body.minZ + 0.01, body.maxX - 0.01, body.maxY + 0.25, body.maxZ - 0.01);

        if (level.noCollision(mob, headBand)) {
            return false; // nothing overhead: an ordinary climb
        }

        // How thick is what is overhead? Up through the column over the body until it opens.
        var lip = 0;

        while (lip <= VAULT_MAX_LIP && !level.noCollision(mob, headBand.move(0.0, lip, 0.0))) {
            lip++;
        }

        if (lip > VAULT_MAX_LIP) {
            return false; // a roof, not a lip
        }

        // The swing: out a block and up past the lip's top must be open air for the whole body at its full width, which
        // it
        // gets back the moment it lets go. Straight out from the held wall first, then the other three ways: in an
        // inside
        // corner the wall it holds may not be the one the ledge juts from.
        var rise = lip + 0.5;
        var fullBody = mob.getType().getDimensions().scale(mob.getScale()).makeBoundingBox(mob.position());
        var held = new Vec3(up.x, 0.0, up.z).normalize();
        Vec3 out = null;

        for (var way : new Vec3[] { held, new Vec3(-held.z, 0.0, held.x), new Vec3(held.z, 0.0, -held.x), held.scale(-1.0) }) {
            var swung = fullBody.move(way.scale(1.0));

            if (level.noCollision(mob, swung) && level.noCollision(mob, swung.expandTowards(0.0, rise, 0.0))) {
                out = way;
                break;
            }
        }

        if (out == null) {
            return false;
        }

        // A vault that keeps landing back under the same lip (three at one spot inside ten seconds) is not working:
        // leave
        // that lip to the route (its way round, or its stall handling) instead of bouncing off it forever.
        var now = level.getGameTime();
        var here = mob.position();
        state.vaultRepeats = state.lastVaultPosition != null
            && now - state.lastVaultTime <= VAULT_REPEAT_TICKS
            && state.lastVaultPosition.distanceToSqr(here) < 2.0 * 2.0
                ? state.vaultRepeats + 1
                : 1;

        if (state.vaultRepeats > MAX_VAULTS) {
            return false;
        }

        state.lastVaultPosition = here;
        state.lastVaultTime = now;

        letGo(mob, state, false, "vaulting out round a lip " + lip + " thick");
        state.vaultPush = out.scale(VAULT_OUT);
        state.vaultTicks = VAULT_TICKS;
        // It may take hold of the lip's outer face (or whatever it finds) as soon as the swing is done.
        state.reattachCooldown = VAULT_TICKS;
        mob.setDeltaMovement(state.vaultPush.x, VAULT_UP, state.vaultPush.z);
        mob.hasImpulse = true;
        mob.fallDistance = 0.0f;

        // The route it was following led into the lip; plan again from the far side, but only once it is there. A route
        // planned from a body in mid-swing starts somewhere the body won't be when it next takes hold. The route is
        // asked for
        // when it next takes hold, or lands.
        state.replanAfterVault = true;

        return true;
    }

    /** Asks for the route a vault is owed, now that the body is somewhere a route can start from. */
    private static void replanAfterVault(Mob mob, SurfaceClimbState state) {
        if (!state.replanAfterVault) {
            return;
        }

        state.replanAfterVault = false;

        if (mob instanceof com.blib.api.common.pathfinding.v1.navigator.PathNavigatorUser user) {
            user.getPathNavigator().requestReplan();
        }
    }

    /** Holds the vault's outward swing for its few ticks, against air drag. */
    private static void continueVault(Mob mob, SurfaceClimbState state) {
        state.vaultTicks--;
        var motion = mob.getDeltaMovement();
        mob.setDeltaMovement(state.vaultPush.x, motion.y, state.vaultPush.z);
        mob.fallDistance = 0.0f;
    }

    /** {@return a point, to a tenth of a block, for the climb log} */
    private static String describePoint(Vec3 point) {
        return String.format(java.util.Locale.ROOT, "%.1f,%.1f,%.1f", point.x, point.y, point.z);
    }

    /** {@return the held face, in words, for the climb log} */
    private static String describeFace(Vec3 up) {
        if (up.y < -0.5) {
            return "a ceiling";
        }

        if (up.x > 0.5) {
            return "a wall to the west";
        }

        if (up.x < -0.5) {
            return "a wall to the east";
        }

        return up.z > 0.5 ? "a wall to the north" : "a wall to the south";
    }

    /** Ticks the grip must keep asking for the other shape before the body changes to it. */
    private static final int SHAPE_CHANGE_TICKS = 4;

    /** {@return whether the step after the current one is a hold on a wall or ceiling} */
    private static boolean nextStepIsSurface(PathNavigatorApi navigator) {
        var path = navigator.getState().getCurrentPath();

        if (path == null) {
            return false;
        }

        var next = path.getCurrentNodeIndex() + 1;

        return next < path.getNodeCount() && path.getNode(next).isSurface();
    }

    private static double climbSpeed(PathfinderMob mob, PathSurfaceClimber climber, double speedMultiplier) {
        return mob.getAttributeValue(Attributes.MOVEMENT_SPEED)
            * speedMultiplier
            * Math.max(0.05, climber.blib$getSurfaceClimbSpeedFactor())
            * CLIMB_SPEED_SCALE;
    }

    /** Turns the body to face where it is going along the surface, or the face itself when it is not moving. */
    private static void faceAlong(Mob mob, Vec3 motion, Vec3 up) {
        var horizontal = new Vec3(motion.x, 0.0, motion.z);
        Vec3 facing;

        if (horizontal.lengthSqr() > 1.0E-4) {
            facing = horizontal;
        } else if (Math.abs(up.y) < 0.5) {
            facing = up.scale(-1.0); // climbing straight up or down a wall: face the wall
        } else {
            return;
        }

        var yaw = (float) (Mth.atan2(facing.z, facing.x) * Mth.RAD_TO_DEG) - 90.0f;
        mob.setYRot(yaw);
        mob.yBodyRot = yaw;
        mob.yHeadRot = yaw;
    }

    /** The direction of travel projected onto the held surface, falling back to the body's facing. */
    private static Vec3 tangentForward(Mob mob, Vec3 up, Vec3 motion) {
        var forward = motion.subtract(up.scale(motion.dot(up)));

        if (forward.lengthSqr() < 1.0E-4) {
            forward = Vec3.directionFromRotation(0.0f, mob.getYRot());
            forward = forward.subtract(up.scale(forward.dot(up)));
        }

        if (forward.lengthSqr() < 1.0E-4) {
            forward = WORLD_UP.subtract(up.scale(up.y));
        }

        return forward.lengthSqr() < 1.0E-4 ? new Vec3(0.0, 0.0, 1.0) : forward.normalize();
    }

    // ---------------------------------------------------------------- probing

    /**
     * The face the body holds, from the real blocks around its box.
     *
     * @param up       the direction away from the surface held
     * @param distance the gap between the box and that face
     */
    record Grip(
        Vec3 up,
        double distance
    ) {}

    /**
     * {@return the nearest gripping face within reach of the body, or null} Liquids,
     * {@code blib:pathfinding/unclimbable} blocks and the floor below never grip.
     *
     * @param mob       the mob
     * @param ceilings  whether a ceiling counts
     * @param currentUp the face held now, for the turning penalty; null when grabbing
     */
    static @Nullable Grip probeGrip(Mob mob, boolean ceilings, @Nullable Vec3 currentUp) {
        var level = mob.level();
        var body = mob.getBoundingBox();
        var passesFences = mob instanceof ThinBarrierPasser passer && passer.blib$passesThinBarriers();
        var reach = GRIP_REACH;

        var west = new AABB(body.minX - reach, body.minY, body.minZ - reach, body.minX, body.maxY, body.maxZ + reach);
        var east = new AABB(body.maxX, body.minY, body.minZ - reach, body.maxX + reach, body.maxY, body.maxZ + reach);
        var north = new AABB(body.minX - reach, body.minY, body.minZ - reach, body.maxX + reach, body.maxY, body.minZ);
        var south = new AABB(body.minX - reach, body.minY, body.maxZ, body.maxX + reach, body.maxY, body.maxZ + reach);
        var ceiling = new AABB(body.minX, body.maxY, body.minZ, body.maxX, body.maxY + CEILING_GRIP_REACH, body.maxZ);

        // Smallest gap per face: west, east, north, south, ceiling.
        var gaps = new double[] { Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE };
        // And whether that face is squarely beside the body, or only reached round one of its corners.
        var square = new boolean[5];
        var westSquare = new AABB(body.minX - reach, body.minY, body.minZ, body.minX, body.maxY, body.maxZ);
        var eastSquare = new AABB(body.maxX, body.minY, body.minZ, body.maxX + reach, body.maxY, body.maxZ);
        var northSquare = new AABB(body.minX, body.minY, body.minZ - reach, body.maxX, body.maxY, body.minZ);
        var southSquare = new AABB(body.minX, body.minY, body.maxZ, body.maxX, body.maxY, body.maxZ + reach);

        var minX = Mth.floor(body.minX - reach);
        var maxX = Mth.floor(body.maxX + reach);
        var minY = Mth.floor(body.minY);
        var maxY = Mth.floor(body.maxY + (ceilings ? CEILING_GRIP_REACH : 0.0));
        var minZ = Mth.floor(body.minZ - reach);
        var maxZ = Mth.floor(body.maxZ + reach);
        var cursor = new BlockPos.MutableBlockPos();

        for (var x = minX; x <= maxX; x++) {
            for (var y = minY; y <= maxY; y++) {
                for (var z = minZ; z <= maxZ; z++) {
                    cursor.set(x, y, z);
                    var state = level.getBlockState(cursor);

                    if (state.isAir() || state.liquid() || state.is(BLibBlockTags.UNCLIMBABLE)) {
                        continue;
                    }

                    // Not held by a mob that passes straight through it (the planner agrees).
                    if (passesFences && isFenceOrGate(state)) {
                        continue;
                    }

                    var shape = state.getCollisionShape(level, cursor, CollisionContext.empty());

                    if (shape.isEmpty()) {
                        continue;
                    }

                    for (var box : shape.toAabbs()) {
                        var placed = box.move(x, y, z);

                        if (placed.intersects(west)) {
                            gaps[0] = Math.min(gaps[0], Math.max(0.0, body.minX - placed.maxX));
                            square[0] |= placed.intersects(westSquare);
                        }

                        if (placed.intersects(east)) {
                            gaps[1] = Math.min(gaps[1], Math.max(0.0, placed.minX - body.maxX));
                            square[1] |= placed.intersects(eastSquare);
                        }

                        if (placed.intersects(north)) {
                            gaps[2] = Math.min(gaps[2], Math.max(0.0, body.minZ - placed.maxZ));
                            square[2] |= placed.intersects(northSquare);
                        }

                        if (placed.intersects(south)) {
                            gaps[3] = Math.min(gaps[3], Math.max(0.0, placed.minZ - body.maxZ));
                            square[3] |= placed.intersects(southSquare);
                        }

                        if (ceilings && placed.intersects(ceiling)) {
                            gaps[4] = Math.min(gaps[4], Math.max(0.0, placed.minY - body.maxY));
                            square[4] = true;
                        }
                    }
                }
            }
        }

        Grip best = null;
        var bestScore = Double.MAX_VALUE;
        var anySquareWall = square[0] || square[1] || square[2] || square[3];

        for (var face = 0; face < gaps.length; face++) {
            if (gaps[face] == Double.MAX_VALUE) {
                continue;
            }

            var up = switch (face) {
                case 0 -> new Vec3(1.0, 0.0, 0.0); // wall to the west: away from it is east
                case 1 -> new Vec3(-1.0, 0.0, 0.0);
                case 2 -> new Vec3(0.0, 0.0, 1.0);
                case 3 -> new Vec3(0.0, 0.0, -1.0);
                default -> new Vec3(0.0, -1.0, 0.0); // ceiling: away from it is down
            };

            var score = gaps[face];

            if (currentUp != null && up.dot(currentUp) < 0.5) {
                score += GRIP_HYSTERESIS;
            }

            // Prefer a face squarely beside the body over one only reached round a corner, so the body is not drawn
            // against
            // open air beside a diagonal block. A corner-only wall still wins when it is the only wall.
            if (face < 4 && !square[face] && anySquareWall) {
                score += CORNER_GRIP_PENALTY;
            }

            if (score < bestScore) {
                bestScore = score;
                best = new Grip(up, gaps[face]);
            }
        }

        return best;
    }

    private SurfaceClimbController() {
        throw new UnsupportedOperationException();
    }
}
