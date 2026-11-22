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
 * Nov 9 - moves a {@link PathSurfaceClimber} along the wall and ceiling parts of a planned route.
 * <p>
 * ⭐ THE PLANNER DECIDES WHERE, THIS DECIDES HOW. The pathfinder says which cells the body passes through; it never says
 * which face is held. That is probed here from the real blocks every tick (the approach Azure's Ovomorphosis shipped on
 * actual xenomorphs, adapted to BLib): the nearest gripping face wins, and one that would turn the body sharply (more
 * than 60 degrees) pays a distance penalty first, so the body does not flip between two walls at a corner.
 * </p>
 * <p>
 * While attached, gravity is off and the mob is moved straight toward its waypoint at its climb speed, with a small
 * pull toward the held face so it stays pressed to it. Losing the grip starts a short grace period (block seams,
 * corners); gravity returns only when it runs out. The move control is left idle while climbing - it can only walk.
 * </p>
 * <p>
 * Letting go: when the next waypoint is ground well below, the mob simply drops; when it is ground beside or above (the
 * floor, or over the top of the wall), it climbs onto it and lets go once standing. A mob that stops being moved along
 * its path (an attack, a pause) holds on where it is and keeps its idle pose.
 * </p>
 */
public final class SurfaceClimbController {

    /**
     * Grip reach beyond the body box. Wider than the planner's on purpose (0.65 there since Nov 11, so that fences,
     * gates and bars are in reach): the real body sits up to a few tenths further from the face the planner counted on,
     * and equal reaches would let the planner promise a grip the body then cannot find.
     */
    private static final double GRIP_REACH = 0.8;

    /** Turning the body more than 60 degrees costs this much extra distance (Ovomorphosis's value). */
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
        // ⚠ And stop pushing at it while the new route is worked out (a few ticks, in the background): carrying on into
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
     * The highest the top may be above the feet for the crest hop, in blocks - YautjaClimb's MANTLE_REACH. The hop is a
     * jump (about 1.25 blocks of lift), so until the top is this close the body keeps climbing instead of hopping
     * short.
     */
    private static final double CREST_HOP_REACH = 1.1;

    /** The farthest the landing may be across from the body, in blocks: the far side of a one-block lip and a bit. */
    private static final double CREST_HOP_ACROSS = 1.75;

    /** The hop's lift, blocks per tick: a vanilla jump, YautjaClimb's MANTLE_UP. */
    private static final double CREST_HOP_UP = 0.42;

    /** The push across onto the top, blocks per tick, held for the follow-through. */
    private static final double CREST_HOP_ACROSS_SPEED = 0.2;

    /** Ticks the push across is held: long enough to rise past the edge and land on top. */
    private static final int CREST_HOP_TICKS = 8;

    /** Crest hops at about the same spot within this many ticks count as one repeating, failing attempt. */
    private static final long CREST_HOP_REPEAT_TICKS = 200L;

    /** Repeated crest hops at one spot before it gives the climb up. YautjaClimb's mantle guard. */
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

        // Nov 12 - half way through a railing: nothing else moves it until it is out the other side (see
        // tryPassRailing).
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
        // Nov 13 - a tall body's flat height is its own (a predalien's is two blocks, not one).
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
        // Nov 9 - off the wall into a crawl-height opening: the body goes in flat and is crawling once inside.
        var intoCrawlSpace = node != null && !surfaceWaypoint && node.getPosture().isCrawling();

        if (!state.attached) {
            if (!surfaceWaypoint || state.reattachCooldown > 0 || mob.isUnderWater()) {
                return false;
            }

            var grip = probeGrip(mob, surfaceConfig.ceilings(), null);

            if (grip == null) {
                return false; // not at the wall yet: walk or swim to it the ordinary way
            }

            // 🚨 Nov 12 - GRAB ONLY WHAT THE CLIMBING BODY CAN STILL REACH. [tester] praetorians on the cliff "attempt
            // to jump to the nearby wall ... but end up failing instead of continuing to climb". [log, 0.3.12x] 70 of
            // one session's 72 lost grips were praetorians', and most were the same two lines over and over at the
            // foot of a wall: "grabbed the wall" at y 72, "lost its grip (no wall or ceiling in reach)" at y 73.
            // The wall is looked for from the body as it STANDS, and the moment it takes hold its box narrows to the
            // climbing width - about its middle, so each side draws back from the wall. A warrior's draws back a tenth
            // of a block; a praetorian's, a fifth. Walking up to a wall, the first tick the wall comes into reach is
            // the tick it grabs, at the far end of that reach - and for a praetorian the far fifth of the reach is out
            // of reach an instant later. It held on for the few ticks' grace, climbed most of a block, and fell.
            // It now walks that last step closer first: it grabs when the wall is within what it can hold narrowed.
            if (Math.abs(grip.up().y) < 0.5 && grip.distance() > GRIP_REACH - narrowingOnAttach(mob)) {
                return false;
            }

            attach(mob, state);
        }

        state.lastDriveGameTime = mob.level().getGameTime();
        state.holdTicks = 0;

        // Nov 11 - the next step is on the far side of the wall it is holding, over its top: vault it (see
        // tryVaultOver).
        // Nov 12 - a railing at the top of its climb is passed straight through, before any hop over it is tried.
        if (!intoCrawlSpace && tryPassRailing(mob, state, waypointCenter, surfaceWaypoint)) {
            return true;
        }

        var beyondHeldWall = !intoCrawlSpace && isBeyondHeldWall(mob, state, waypointCenter);

        if (beyondHeldWall && tryVaultOver(mob, state, waypointCenter)) {
            return true;
        }

        // Nov 10 - LEDGE BRIDGING. [tester] climbers were "geeking and spazzing" up jagged cliffs: the route there
        // alternates wall, one-block ledge, wall, and the body let go on every ledge (flipping upright, gravity on) and
        // grabbed again a tick later. A ground step whose NEXT step is back on the wall is a foothold, not the end of
        // the climb: it stays attached and steps across it.
        // Nov 12 - a floor far enough below to be a DROP is never "stepped across without letting go", whatever comes
        // after it: carried there holding on, a body bound for a landing off to one side (see pushAcrossForDrop) would
        // be walked out into the air and lose its grip half way.
        var bridging = !surfaceWaypoint
            && !intoCrawlSpace
            && waypointCenter.y >= mob.getY() - LET_GO_DROP
            && nextStepIsSurface(navigator);

        if (bridging && state.attached && state.bridgeLoggedNode != node && SurfaceClimbDebug.isEnabled()) {
            state.bridgeLoggedNode = node;
            SurfaceClimbDebug.log(mob, "stepping across a ledge without letting go");
        }

        if (!surfaceWaypoint && !bridging) {
            // Leaving the surface for the ground.
            // ⚠ Nov 11 - not a drop when the step below is on the FAR side of the wall it holds: letting go here would
            // only land it at the wall's foot on this side. (If the vault over was refused, the stall handling routes
            // it another way.)
            var dropsBelow = waypointCenter.y < mob.getY() - LET_GO_DROP && !beyondHeldWall;

            // Nov 12 - "on the ground" is also "a floor just under it": a body holding a wall a third of a block above
            // the floor it is about to walk on is not standing, by the game's reckoning, so it used to HOP at a floor
            // level with its feet - [climb report] "hop onto the top at -82.5,72.0,143.5 failed 3 times" from 72.3.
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

                // Nov 12 - a drop whose landing is off to one side (stepping off a hold over a railing, see
                // UnifiedTerrainEvaluator.surfaceLetGoSideways): pushed across just far enough to come down on it. A
                // body in the air steers too little to get there by itself, and straight down is the fence.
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
     * 🚨 Nov 10 - THE CREST HOP, taken from the yautja's climb (YautjaClimb.mantle), which had this exact problem and
     * solved it. [tester] "still seems to get stuck at the apex of the climb almost like they dont know when to let go
     * or cant figure out they reached the top and need to turn to stand on the ground". [log] drones one block under
     * the top of a pillar, the next step of their route on top of it, never moving.
     * <p>
     * The climb used to finish by CRAWLING over the edge: no gravity, the body slid toward the step on top, and let go
     * only once something reported it standing - which never happens while gravity is off, and a body pressed into the
     * face it is cresting has nothing to stand on until it is already over. The yautja's answer is a hop: once the top
     * is within a jump of the feet and there is room on top to stand, let go and jump onto it, with a push across held
     * for a few ticks (the push is lost each tick the body is still against the face, so it is held, not given once).
     * Gravity, ordinary collision and the ground route take it from there, the same as any jump onto a ledge.
     * </p>
     * <p>
     * And its guard: a hop that keeps not landing (three at the same spot inside ten seconds) gives the climb up for a
     * while, instead of hopping at the same top for ever.
     * </p>
     *
     * @return true when it hopped (or gave up), and this tick's movement is done
     */
    /**
     * 🚨 Nov 11 - THE VAULT OVER: up, across the top of the wall being held, and down its far side. [stated] "build
     * that move". The planner's half is UnifiedTerrainEvaluator.surfaceOverAndDown: a wall with no top to stand on (a
     * row of trapdoor boards, fences, panes, bars) is climbed over to the first floor beyond it.
     * <p>
     * It is the crest hop with a different target: the hop is sized to clear the wall's top (found here by raising the
     * body a quarter block at a time until the way across is open), the push across is held until the body is over the
     * landing, and gravity does the rest. Taken only when all of this is true:
     * </p>
     * <ul>
     * <li>it is holding a WALL, upright, and the next step lies beyond that wall, level with it or below;</li>
     * <li>at its own height something really is in the way (otherwise the step is an ordinary one);</li>
     * <li>the top is within a hop ({@value #VAULT_OVER_REACH} blocks), with room above the body to rise that far;</li>
     * <li>the far side is open all the way down to the landing, with room to stand there.</li>
     * </ul>
     * The same guard as the hop: three at one spot inside ten seconds gives that way up for a while.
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
     * 🚨 Nov 12 - THROUGH THE RAILING AT THE TOP OF A CLIMB (the planner's side and the user's words are at
     * UnifiedTerrainEvaluator.surfaceThroughRailing). The body, holding a wall, with the next step of its route on the
     * far side of a railing it holds - a floor at its level or below, or the hold on the railing's outer face - is
     * carried straight through that one block: a level line from where it is to the middle of the block beyond, a fifth
     * of a block a tick, with its collision off for those ticks and nothing else moving it.
     * <p>
     * Checked again here, against the world as it is this tick, because a route is a few ticks old: the block is still
     * a thin barrier with a shape (a gate may have opened, a fence been broken - then this is not needed and the
     * ordinary rules carry on); it stands on an EDGE (no block under the space on one side of it - a fence with floor
     * both sides is never passed through); and the whole standing body has room at the far end.
     * </p>
     * <p>
     * Collision off means every block, for half a second, along a line two blocks long whose far end was just checked
     * and whose middle is the railing. The game does not hurt a body for being in a wall while it is off.
     * </p>
     *
     * @return true when the pass began, and this tick's movement is done
     */
    private static boolean tryPassRailing(Mob mob, SurfaceClimbState state, Vec3 waypoint, boolean surfaceWaypoint) {
        var up = state.up;

        if (!state.attached || up == null || Math.abs(up.y) > 0.5 || state.isFlat() || state.isMantling() || mob.getBbWidth() > 1.0f) {
            return false;
        }

        // (review pass) A mob fences do not stop at all (ThinBarrierPasser) needs no carrying: it walks.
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

        // ⚠ (review pass) NOT "only through the wall it is holding": the planner offers this move from any hold with a
        // railing beside it, and a climber on one wall with a balcony's railing at its elbow is holding the wall, not
        // the railing. Asked for here, that route was planned and then never taken. The railing being between the
        // body and the next step of its route (checked below) is what matters.
        var level = mob.level();

        // ⚠ (review pass) The railing's own level, found from the body, not assumed from it: a body counted as arrived
        // at its hold may be more than half a block above or below that hold's height, and a fence is a block and a
        // half tall - so the block the feet are level with, the one a rounding puts them in, or the one just below
        // whose top still stands above the feet.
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

        // 🚨 (review pass) MOVED BY SOMETHING ELSE - LET IT GO. This is the one place in the climb that puts a body at
        // a worked-out spot outright each tick, so anything else that moves the mob in that half second - a hive vent
        // hop (HiveVents teleports the traveller), a command, a portal - would have been undone the next tick: the
        // body hauled back to the railing from wherever it had been sent. Where the body is not near the spot the
        // pass last left it, the pass is over and the body stays where it now is.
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
     * 🚨 Nov 12 - WHAT A XENOMORPH PASSES THROUGH, IT BREAKS. [stated] "when the hitbox of any xeno passes through a
     * fence it breaks the fence. This only doesnt happen in protected chunks or mob [griefing] is off." And: "fence
     * pens were never supposed to hold them. They can break fences".
     * <p>
     * Every fence or fence gate whose collision shape the body is actually inside is destroyed, and drops what it would
     * for a player ("Fences should drop") - unlike the blocks a path digs through, which drop nothing. Only those two:
     * a railing that is a wall block, a pane or bars is passed and left standing. Not where it may not be:
     * </p>
     * <ul>
     * <li>the mobGriefing game rule is off;</li>
     * <li>the chunk is protected (BLib's territory: a claim whose faction does not allow mob griefing - the same test
     * the mob-griefing event and the enderman rules ask);</li>
     * <li>the mob's own block-breaking rules refuse the block (PathBlockBreakingConfig.canBreak: too hard, a block
     * entity, a block tagged immune, its own hive's resin).</li>
     * </ul>
     * <p>
     * Where it may not break one, it still passes through it - that is the pass-through's whole point.
     * </p>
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

                    // ⚠ (review pass) Fences and fence gates, and nothing else - also for a body carried through a
                    // railing. [stated] "it breaks the fence". A railing can be a wall block, a pane or bars, and in
                    // the
                    // human mod those are base walls, industrial glass and steel or titanium bars: passed at the top of
                    // a climb, as any railing is, but never broken by passing.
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

                    // Nov 12 - [stated] "Fences should drop": broken as a player's hand would break it, drops and all.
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
     * Nov 12 - 1.75, from 1.25. [tester] "fences continue to be a foil to our girls". A fence is a block and a half
     * tall. From the hold the route planned beside its top half the old reach was plenty - but a body that had slid
     * down to the foot of the fence (pressed against it, standing on the rim of the floor the fence stands on) was a
     * quarter of a block short of ever vaulting it again. The hop itself carries two blocks.
     * </p>
     */
    private static final double VAULT_OVER_REACH = 1.75;

    /** How finely (in blocks) the height of the wall's top is looked for. */
    private static final double VAULT_OVER_STEP = 0.25;

    /**
     * Ticks the push across is held on a vault over: longer than the hop's - it waits to clear the top, then crosses.
     */
    private static final int VAULT_OVER_TICKS = 18;

    /**
     * Counts a hop or a vault from here, and gives this way up when it is the third at about this spot inside ten
     * seconds: the landing is left out of its routes for a while and the climb is let go.
     *
     * @return true when it gave up (the body has let go)
     */
    /** Two hops aimed within this (in blocks) of each other are at the same top. */
    private static final double SAME_LANDING = 0.75;

    private static boolean hopKeepsFailing(Mob mob, SurfaceClimbState state, Vec3 landing, String what) {
        var now = mob.level().getGameTime();
        var here = mob.position();
        // 🚨 Nov 12 - THE SAME TOP, not "somewhere near the last hop". [every log, builds r to w] 51 times a climb was
        // given up as "hop onto the top ... failed 3 times" - and for 34 of them the three hops had started from two
        // or three DIFFERENT blocks: a staircase of ledges up a cave wall, the steps of a shingle roof, a slope of
        // one-block stone steps. Each hop had worked; it was the next step's hop, a block and a half further on,
        // that was counted as the same one failing again - and on the third the climb was dropped, the landing
        // struck from its routes and the body made to let go. This counted hops by where they STARTED, within two
        // and a half blocks. It now counts hops aimed at the same landing.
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

        // Room on top for the whole standing body - not the narrow climbing one - or the hop lands in the underside
        // of whatever is over the top (YautjaClimb.isAtTop's landing rule).
        var standing = mob.getType().getDimensions().scale(mob.getScale()).makeBoundingBox(landing.add(0.0, 0.01, 0.0));

        if (!mob.level().noCollision(mob, standing)) {
            return false;
        }

        // Nov 11 - and nothing thin standing between here and there at that height: a trapdoor or a pane on the edge of
        // the top is a wall the hop only bounces off. Checked halfway back along the way it travels (a hair narrower
        // across, so a taller board beside the gap it is aiming for does not count).
        var back = Math.abs(dx) >= Math.abs(dz) ? new Vec3(-dx * 0.5, 0.0, 0.0) : new Vec3(0.0, 0.0, -dz * 0.5);
        var alongX = Math.abs(dx) >= Math.abs(dz);

        if (!mob.level().noCollision(mob, standing.move(back).deflate(alongX ? 0.0 : 0.1, 0.0, alongX ? 0.1 : 0.0))) {
            return false;
        }

        // And open air straight up from where it is, as high as the hop goes: under a ledge or a ceiling a hop only
        // bangs
        // into the underside (the yautja's "hop clears lip" rule). There the route goes out round the edge first, the
        // ordinary way, and the hop happens from beside it.
        // ⚠ Nov 11 - at the width it will HAVE. This tested the narrow climbing body; letting go gives the full width
        // back, and [climb reports] three drones in a gatehouse each "hop onto the top ... failed 3 times": an open
        // trapdoor (a thin upright board) stood over the edge of their column - clear of the narrow body, square in the
        // way of the full one, which jumped into its underside every time. The test is now the full body, moved off the
        // face by the width it gains (as letting go moves it), and a hair narrower so the face itself never counts.
        // ⚠ (review pass) and at its full HEIGHT: a body lying flat under something stands up when it lets go.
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
     * a vanilla jump (0.42, the yautja's mantle) for a top level with the feet, rising to {@value #CREST_HOP_MAX_UP}
     * for one a full block above - never short, and never a launch over the far side of a narrow top. Runs once per
     * hop.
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
     * Nov 10 - carries a mantle on between the ticks its route drives it, as {@link #coast} does a climb. Before this,
     * one undriven tick dropped the body off the lip it was halfway over - and a mantle now happens to drones and
     * facehuggers too, whose move actions do not all drive every tick. Only while the route is still live and was
     * driven in the last {@value #COAST_TICKS} ticks; its own phases, its own timeout.
     *
     * @return true when it was moved
     */
    private static boolean continueMantle(Mob mob, SurfaceClimbState state) {
        // 🚨 Nov 12 - A MANTLE ONCE BEGUN IS FINISHED. [log, 0.3.12x] "mantling over a lip toward 1053,78,76" from y
        // 73,
        // then at y 77 - a block from done - "let go: mantle abandoned - nothing driving it", and the warrior fell back
        // down the tower; four of those in the session. The chase had stopped driving its route for a moment (it gives
        // a target up, or asks for a new route, and starts again), and this carried a mantle on only while the route
        // was live. A body hanging half way over a lip has one sensible thing to do whatever its plans now are: get
        // onto the ledge. The mantle's own time limit is what ends one that cannot finish.
        if (
            !(mob instanceof PathfinderMob pathfinder)
                || state.mantleNode == null
                || state.mantleLanding == null
                || state.coastSpeed <= 0.0 // never driven at a speed: nothing to carry on at
        ) {
            return false;
        }

        // driveMantle stamps this tick as driven; keep the last REAL drive, so the grace runs out when the route stays
        // silent.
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
     * 🚨 Nov 10 - KEEPS A CLIMBER MOVING BETWEEN THE TICKS ITS ROUTE IS DRIVEN. [log] drones on the temple walls
     * "holding still (1 ticks), nothing moving it: actions=[WanderAction] route=following at 488,87,32 GROUND" for 47
     * seconds, and with MoveToTargetAction while a re-plan was out. A walking mob never notices a tick its route is not
     * driven: vanilla MoveControl keeps walking it to the last wanted position. A climber did nothing but hold on - and
     * the wander drives its route once a second, a chase not at all while a background search is running. So it sat
     * just under the lip of a walkway ("they get stuck or just sit"). It now keeps climbing toward the waypoint it was
     * last given while its route is still live, exactly as a walker keeps walking.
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

        // Nov 13 - the eased placement of the body (SurfaceClimbState.easeOrientation): the server's limb hitboxes use
        // it too, so it is stepped here as it is on the client.
        state.easeOrientation();

        if (state.reattachCooldown > 0) {
            state.reattachCooldown--;
        }

        if (state.droppingFromClimb && (mob.onGround() || mob.isInWater())) {
            state.droppingFromClimb = false;
            state.landedFromClimb = mob.onGround();
            replanAfterVault(mob, state);
        }

        // Nov 12 - a mob that fences do not stop breaks the ones its body is in (see breakBarriersInBody); every other
        // tick.
        // (review pass) Only a live one with its AI on, moving about in the ordinary way: not a corpse, not a mob set
        // up as a display, and not a queen in her spectator dig, who travels through the ground with her collision
        // off and would otherwise take out every fence along a line she is not really walking.
        if (
            (mob.tickCount & 1) == 0
                && mob.isAlive()
                && !mob.isNoAi()
                && !mob.noPhysics
                && mob instanceof ThinBarrierPasser passer
                && passer.blib$passesThinBarriers()
        ) {
            // (review pass) Brought up short against something: reach a little past the body as well. A fence from
            // another mod can give itself its own collision, which the pass-through cannot see; the planner would
            // still route this mob across it, and it would stand against it. Broken, it is no longer in the way.
            breakBarriersInBody(mob, mob.horizontalCollision ? COLLIDED_BREAK_REACH : 0.0);
        }

        // Nov 12 - a pass through a railing runs to its end here, a step a tick, whoever is or is not driving the
        // route.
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

        // A mantle missed by its route for a tick or two (a re-plan landing, a move action that drives every few ticks)
        // is
        // carried on from where it is, as a climb is (coast); one left with no live route is abandoned.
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

        // Nov 10 - /blib debug climbing: say WHY nothing is moving it, when it starts and once a second after.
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

        // 🚨 Nov 11 - RISE CLEAR OF A STEP BEFORE CROSSING ONTO IT. [tester] "difficulty with more complicated terrain:
        // the
        // points in-between blocks where slabs, trapdoors and walls are present". [climb reports, 0.3.12r] fifteen of
        // nineteen failures were one thing: a climber beside a bottom slab or a closed trapdoor, its next step the top
        // of
        // it - half a block up, or three sixteenths - "blocked short of 3280.5,88.5,-399.5 (ground)", never moving.
        // The body was steered in a straight line at the step's top edge. The slab stopped the sideways half of that
        // move, so only the upward half happened - and that half shrinks as the feet near the edge's height, so they
        // crept up to a hair BELOW it and never over: still blocked, for ever. (A full block hides this: the hop over
        // the top takes those. A step onto a low ledge in the middle of a climb is crawled, and it stuck.) Until the
        // body is over the step, it now aims a little ABOVE the step's top, so it rises clear and then crosses.
        // ⚠ (review pass) Only when something really is in the way of going straight across at this height - a step's
        // side, or the wall it is cresting. Walking a level ledge with nothing in front must not bob up and down.
        // ⚠ Nov 11 - and it KEEPS rising while the way across is still blocked, up to a little over half a block above
        // where the route put the step. [climb report] a drone "blocked short" of a floor the route had at 77.0 that
        // was
        // the top of a fence, 77.5: it rose its 0.15, was still against the fence, and stopped. What is in the way
        // decides how high it goes, not the number the route wrote down.
        // ⚠ And the same for a sideways step to the next HOLD, by the height of a sill: the planner lets a climbing
        // step
        // across pass over anything up to 0.3 high on the edge between two blocks (the top of a trapdoor board, a
        // carpet), and a body level with that top to the last hair is still caught on it.
        // 🚨 Nov 12 - ...BUT NOT UP INTO SOMETHING OVERHEAD. [tester, 0.3.12w] in the cave "some continue to find
        // themselves
        // getting stuck or jammed in place". [climb reports] 26 of them, a handful of spots, one pattern: the next hold
        // is under a LOWER piece of roof - gravel over it at -84,88,144, stone at the others - and the body, a third of
        // a block higher than that hold, has to come DOWN level with it to pass under. The rule above saw "something is
        // in the way across" and did the only thing it knew: it rose. Into the gravel, and stayed there ("wedged on an
        // edge" twenty times at one spot, by every warrior that came that way).
        // What is in the way decides: where the body would get across at the HOLD'S OWN HEIGHT, it is above a lintel,
        // not below a sill, and it comes straight down to that height first. And a hold that only takes a body lying
        // flat (or a crawl-height opening) has a hundredth of a block to spare: the body is brought level with it - up
        // or down, a hair above its floor - and only then goes in; it is never "risen clear" into its lintel.
        var sidewaysHold = surfaceWaypoint && Math.abs(offset.y) < LEDGE_SIDEWAYS;
        var lowEntry = intoCrawlSpace
            || (surfaceWaypoint
                && ceilings
                && state.flatCapable
                && offset.lengthSqr() < FLAT_HOLD_LOOKAHEAD * FLAT_HOLD_LOOKAHEAD
                && !uprightFitsAt(mob, waypoint));
        var levelFirst = false;
        var levelDrop = offset.y;

        // 🚨 Nov 12 - AND UP FIRST FOR A HOLD THAT IS UP AND ACROSS, OVER A LEDGE. [climb reports, 0.3.12w] both of the
        // crusher's: at -100,89,147 and at -90,79,136 it was "blocked short" of a hold one block up and one across,
        // "wedged on an edge" twice each. A crusher is planned two blocks wide, so the next hold of its route can sit
        // with a block under one corner of it (stone at -101,89,148; bauxite at -91,79,135) and still be a hold, not
        // a floor: a narrow body's cell over a block is somewhere to STAND, and the step rules above get it up there.
        // For this one nothing did. It was steered in a straight line at the hold; the block's side stopped the part
        // of that across, and the part upward shrank to nothing as its feet neared the block's top - the same creep
        // to a hair below an edge the first rule here was written for, on the one kind of step that rule left out.
        // Where the way across is blocked at this height and open at the hold's, it now rises to the hold's height
        // first (a hair over), then crosses.
        var upAndAcross = surfaceWaypoint && !sidewaysHold && !lowEntry && offset.y > 0.0 && offset.y <= UP_AND_ACROSS_REACH;

        if ((!surfaceWaypoint && offset.y > -LEDGE_MAX_LIFT) || sidewaysHold || upAndAcross || (lowEntry && offset.y > -1.0)) {
            var across = Math.sqrt(offset.x * offset.x + offset.z * offset.z);

            if (across > LEDGE_OVER) {
                var ahead = new Vec3(offset.x, 0.0, offset.z).scale(LEDGE_PROBE / across);
                var box = lowEntry ? flatBoxAtFeet(mob) : mob.getBoundingBox();

                if (!mob.level().noCollision(mob, box.move(ahead))) {
                    // ⚠ (review pass) always a hair ABOVE the hold's own height, never exactly at it: level to the last
                    // digit with a block's top, a body is still caught on that top - and would then be "risen clear"
                    // by the rule below, into the lintel it had just come down from under, and back, for ever.
                    // ⚠ (review pass) and coming DOWN level is for holds only. A step onto a FLOOR keeps the rule it
                    // had: nothing in the logs fails there, and a body is not sent down beside a step it is cresting.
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

                        // Risen level with the ledge's top, the face it was holding is under its feet: nothing is
                        // beside it for the block or so it now crosses. It is not let go for that long.
                        // ⚠ (review pass) only while it really has hold of something: a body already riding out the
                        // grace must not have it topped up every tick, or it would never let go.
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

        // 🚨 Nov 10 - LIE FLAT TO GET UNDER A LEDGE. [tester video + log] at the jungle temple's outcroppings a drone
        // held
        // the wall one block under the jutting course, its route's next step "503.5,97.0,35.5 on a wall" - straight up
        // - and it wedged there, eased off, re-planned, wedged, let go; every drone, every column along that ledge.
        // That
        // step is real: under a ledge the route's hold is a CEILING hold, hung flat (a flat body is one block tall and
        // fits under it; the upright one does not). But the body only lay flat once the CEILING was its nearest grip,
        // and
        // pressed to a wall the wall always is - so it stayed upright and pushed its head into the ledge. Now it also
        // lies flat when the hold it is heading for is above it and the upright body has no room to rise to it.
        // ⚠ And when the hold itself has no room for an upright body, whichever way it lies - beside it or below as
        // well as
        // above. [log, 0.3.12q] 71 times a drone "grabbed the wall" at the foot of a climb and "lost its grip" a block
        // later: the first hold of its route was a flat one under a low ledge, the upright body could not get into it,
        // and from where it stopped there was nothing in reach.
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

        // 🚨 Nov 10 - STEPPING OUT AROUND A LIP. Toward a hold on the SAME face, the waypoint's offset off the face is
        // ignored: the waypoint is a cell centre, the body belongs against the wall, and the pull below keeps it there.
        // But that threw away a step OUT from the face too - the only way round a slab or stair jutting from the wall
        // overhead. [tester] "they hit a slab and then follow that sideways not progressing up": the route stepped out
        // a block to get round it, the body kept only the sideways part, the pull held it under the slab, and it slid
        // along beneath it. A waypoint a cell or more off the face (out, or in to a recess) is now moved to in full,
        // without the pull, until the body is in that cell and grips what it finds there.
        var leavingFace = Math.abs(awayFromFace) > STEP_OFF_FACE;

        // Nov 11 - just wedged: for a few ticks it heads straight for the middle of the next hold (see the wedge
        // below).
        if (state.straightTicks > 0) {
            state.straightTicks--;
            leavingFace = true;
        }

        // 🚨 Nov 11 - NEVER LEAVE THE WALL FOR A HOLD THAT IS NOT THE NEXT ONE. A route's steps are neighbours: the
        // next hold
        // is a block away, a block and a half round a corner. One further off than that means the route and the body
        // are out of step (a route planned from somewhere the body no longer is) - and stepping off the face toward it
        // is stepping into the air: [log] "grabbed the wall" ... "lost its grip (no wall or ceiling in reach)". It
        // holds where it is and asks for a route from here instead.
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

        // 🚨 Nov 11 - UNDER A CEILING THE BODY'S HEIGHT FOLLOWS THE ROUTE. [tester, 0.3.12v] "ceiling climbing to an
        // elevated target ... they reach some sort of a halfway point in which they stop once elevated on a ceiling and
        // seem to not really know when to jump down or pathfind even closer". [log] a warrior under a cave roof at
        // -94,96,144 for thirty-five seconds: a new route every half second, every one of them arriving, the body never
        // moving on - and never once counted as stuck.
        // A cave roof is not level. Where the roof ahead is a block LOWER, the next hold is a block lower too - and two
        // rules pulled against each other. A hold more than three quarters of a block off the roof is steered straight
        // at, so the body came down toward it; nearer than that it was moved ALONG the roof only, and drawn back up to
        // touch the roof it hung from. So it sank to three quarters of a block short, was pulled up, sank again - for
        // ever, a quarter of a block too high to pass under the lower roof, and moving just enough each tick that
        // nothing thought it stuck.
        // Hanging from a ceiling, it is now steered to the height it hangs at in the cell it is ENTERING - hard up
        // under
        // whatever roof is over that cell, or the cell's own height where there is none - and nothing else moves it up
        // or down. One answer per cell, no tug of war.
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

            // 🚨 Nov 10 - NOT "ARRIVED" UNTIL THE ROUTE SAYS SO. [log] three drones at the foot of a pillar, holding
            // the
            // corner of it, followed a fresh 24-step climb for two seconds without moving at all, were judged stuck,
            // waited,
            // re-planned the same route - for a minute. The hold they were heading for was right beside them across the
            // face, but off it by more than the follower accepts as reached (it measures to the middle of the hold's
            // block): only the part of the move ACROSS the face was kept, that part was nothing, and so the body sat
            // pressed to the wall a little short of a waypoint it never reached. With nothing left to do across the
            // face,
            // it now moves the rest of the way - off the face toward the hold's middle - until the follower counts it.
            if (across.length() < COAST_ARRIVED && offset.length() > HOLD_REACHED) {
                leavingFace = true;
            } else {
                offset = across;
            }
        }

        // 🚨 Nov 10 - THE LIP VAULT, from the yautja's climb (YautjaClimb.startVault). [tester] on the jungle temple's
        // outcroppings xenos "get stuck and keep trying to get over those outcroppings, sometimes successful mostly
        // not.
        // They should be able to climb up these flawlessly". A ledge jutting out over the climber is crossed in cells
        // by
        // the route - out from under it, up its outer face, over its top - and every one of those steps has to land
        // just
        // right on slabs, stairs and half-blocks. The yautja never had this problem because it does not step a lip, it
        // VAULTS it: head against the underside, a lip it can clear above that, open air beyond - it swings out and up
        // in one movement and grabs whatever face it finds on the far side. Here the same: the moment the route wants
        // this body UP and its head is already against a lip like that, it vaults; the grip and the route take over
        // again on the other side. A deeper roof, or no room beyond the lip, is still left to the route.
        // ⚠ Not for a body that can lie flat and go under the ledge as its route planned (above): that reads as a
        // crawl,
        // which is what it should look like. Its vault is the fallback, when it wedges anyway (below).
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

        // Nov 10 - UNWEDGING. A body asked to move that has not moved for a while is caught on an edge - the corner of
        // a
        // lip, a slab's rim, the top of a pillar it is pulling itself over. Pressed into the face it can only push
        // harder into the same corner. It eases a little off the face for a tick, which frees the box, and carries on.
        var here = mob.position();
        var stillHere = state.lastClimbPosition != null && state.lastClimbPosition.distanceToSqr(here) < WEDGED_MOVE_SQR;
        state.wedgedTicks = distance > COAST_ARRIVED && stillHere ? state.wedgedTicks + 1 : 0;
        state.lastClimbPosition = here;

        // Nov 11 - and stuck is also "has not got anywhere": three seconds of being steered at a hold without ever
        // leaving half a block of the same spot. The check above only sees a body that is not MOVING, and a body
        // shuffling back and forth on the spot (the ceiling above was one way to do it) never tripped it - so it never
        // eased off, never routed round, never gave up. This is counted as the same thing and handled the same way.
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

            // 🚨 Nov 10 - THE STALL BACKSTOP, from the yautja's climb ([log] drone#1232 eased off the same edge 27
            // times in
            // 40 s, re-planning the same 5-step route between, and never moved). "A second of pushing without gaining
            // ground ends it, whatever the climb was trying to do" - YautjaClimb's rule, and the one that ended its own
            // stuck-at-the-top loops. Three eases off the same spot that did not free it end the push: it plans a way
            // round (below), and lets go only if that fails too - instead of grinding at one edge for ever.
            if (state.unwedgeTries >= MAX_UNWEDGE_TRIES) {
                state.unwedgeTries = 0;
                state.unwedgePosition = null;

                // 🚨 Nov 10 - GO ROUND IT FIRST, LET GO ONLY IF THAT FAILS TOO. [tester] "if there is a block in their
                // way as they ascend they are getting stuck still". The yautja's climb never just pushes into what
                // stops
                // it: it turns to another side, shimmies along the wall to a clear column, or hops the lip. Here the
                // route does that - once it knows. The waypoint it cannot reach is left out of its searches for ten
                // seconds and it plans again from where it hangs, so the new route goes round the block. Only a second
                // stall at the same spot (no way round found) makes it let go.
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

            // 🚨 Nov 11 - AND THEN STRAIGHT FOR THE HOLD, not along the face. [climb reports, 0.3.12t] seven times a
            // drone
            // on a watchtower was "blocked short" of a hold one block up: it was holding a FENCE GATE - a thin board in
            // the middle of its block - and had been drawn in against it, a third of a block further in than its route
            // ran. Straight up from there was the underside of the beam above the gate. Easing off the face a fifth of
            // a
            // block for one tick never got it back out: the pull toward the face returned it before the next try. For
            // the next half second it steers at the hold's middle itself, off the face as far as that takes.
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
                // ⚠ Nov 11 - only a face on the EDGE of its block: a wall, a slab's side, a trapdoor board. A fence, a
                // gate or a bar stands in the MIDDLE of the next block, and closing up to that dragged the body a third
                // of a block out of the column its route was planned in, under whatever juts out above. It holds a
                // thing like that from where it is. (A ceiling is always closed up to: there the body hangs, and
                // nothing is beside it to be dragged under.)
                && (grip.up().y < -0.5 || isFaceOnBlockEdge(mob, grip))
        ) {
            // ⚠ Nov 11 - and a wall is closed up to the distance the ROUTE keeps from it, not to the touch. The planner
            // checks the climbing body in the middle of its block: 0.6 wide, so 0.2 clear of a wall on the block's
            // edge. Pressed flat to the wall instead, the body ran 0.2 inside that line - and [wedges, 0.3.12t: 16 of
            // 86] an open trapdoor in the next block up, a board standing 0.19 proud of the same wall, was squarely in
            // its way where the route had it passing clear. (It is still DRAWN against the wall: the pose places the
            // model by the gap.) A ceiling is closed up to the touch, as before.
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

        // 🚨 Nov 12 - THE TIME A MANTLE GETS GROWS WITH HOW FAR IT HAS TO PULL. [log, 0.3.12v] praetorians at one cave
        // lip: "mantling over a lip toward -102,89,147" from y 83, then "mantle timed out after 100 ticks" at y 89 in
        // its last phase, and again at y 88 - a block, or no blocks, short of done. A praetorian is four blocks tall:
        // its pull up past a lip is six blocks at mantling pace, and that alone took the whole five seconds every
        // mantle was given. The limit is now those five seconds plus the time the pull itself needs.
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

            // Nov 10 - and leave that landing out of its next routes for a while. [log, 0.3.12r] mantles onto jungle
            // leaves timed out and were then planned again, the same one, from the same hold: it now looks for another
            // way over (a different lip, the crawl under, a hop) instead.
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
                    // ⚠ Nov 10 - square up under the clear column BEFORE rising. [log] drones and praetorians timed out
                    // mid-pull ("mantle timed out after 100 ticks", "mantle abandoned") one block short of the top. The
                    // grab hands over within a quarter of a block of the hang point; with half a body (0.3) either
                    // side,
                    // that can leave its edge a few hundredths inside the lip's column, and the rise then catches the
                    // lip's edge on the way up and goes nowhere. The rise starts once it is centred in the clear
                    // column.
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

        // Nov 12 - a grip lost in the middle of a climb is reported with the blocks round it, like every other climb
        // failure (it was only a line in the debug log, with nothing to say what the wall looked like there): [log]
        // praetorians lost their grip higher up the cliff too, at places the log cannot explain without the blocks.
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

        // Nov 10 - the live box narrows to the climbing width as it takes hold (the mob's getDefaultDimensions reads
        // isAttached), the width the planner checked every climbing cell with. Narrowing never pushes into a block.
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
            // Nov 10 - the cooldown is only for a body that lets go in the air, so it cannot re-grab the wall it is
            // falling past. One that stepped off onto a floor or ledge may take the next wall at once: the old flat
            // cooldown left it walking at an air waypoint for half a second after every ledge - half the "spazzing".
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
            // ⚠ The mob first (it may start its crawl for a low opening), THEN the box: refreshing first would grow the
            // body to full standing height inside a crawl-height hole, and the vanilla un-stick would shove it out.
            if (mob instanceof PathSurfaceClimber climber) {
                climber.blib$onSurfaceLetGo(intoCrawlSpace);
            }

            makeRoomToWiden(mob, heldUp);
            mob.refreshDimensions();
        }
    }

    /**
     * 🚨 Nov 10 - LETTING GO MUST NOT GROW THE BODY INTO THE WALL. [tester] praetorians reaching the leaves "jumped up
     * and phased through". A climber holds on with a narrow body pressed flat to the face; letting go gives it back its
     * full width - and grown where it was, the body's wall side ended up INSIDE the leaves (a praetorian narrows from
     * about a block, a large one from more). A body already overlapping a block is not stopped by it, so the hop over
     * the top went straight up through the canopy. Before it widens, the body is moved off the face by exactly the
     * width it gains on that side, if there is room there; only then does it grow.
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
            return; // a ceiling: it drops from it; growing taller is the vanilla un-stick's job, as before
        }

        var shift = away.normalize().scale(Math.max(0.0, (full.width() - mob.getBbWidth()) / 2.0) + 0.01);

        if (mob.level().noCollision(mob, grown.move(shift))) {
            mob.setPos(mob.position().add(shift));
        }
    }

    /**
     * Lies the body flat or stands it back up. Flattening only ever shrinks the box, so it is always safe. Standing up
     * grows it, so it waits until the standing box fits where the body is - never pushing a body into a block, and
     * never letting the vanilla un-stick shove it somewhere the route did not go.
     * <p>
     * Nov 11 - a body taking hold of a CEILING lies flat from its back, not its feet: it stays up against the ceiling
     * it was holding with its head, where it used to shrink to the floor of its cell - a block below the ceiling - and
     * then have to climb back up to it.
     * </p>
     *
     * @param hanging whether it is holding a ceiling
     */
    private static void applyShape(Mob mob, SurfaceClimbState state, boolean flat, boolean hanging) {
        if (flat == state.isFlat()) {
            state.shapeChangeTicks = 0;
            return;
        }

        // Nov 10 - NO FLICKERING BETWEEN SHAPES. In an inside corner under a ledge - a wall beside the body and the
        // ledge
        // overhead - the nearest grip can alternate between the two tick by tick, and every change of shape resized the
        // live box (now that a xenomorph's box really does change) and nudged the body to fit, so it shuddered on the
        // spot and went nowhere. A shape change now needs the grip to ask for it a few ticks running.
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
     * The grip, for the body as it is - or, for a FLAT body that finds nothing to hold, for the same body stood
     * upright.
     * <p>
     * Nov 10 - the other half of lying flat under a ledge: coming out from under it. Out past the ledge's edge the hold
     * is its OUTER FACE, which is at the height of an upright body's shoulders - above a flat body entirely, and not
     * over it either. A flat body there found no grip at all and dropped, where the route (planned for an upright body
     * in that cell) had a perfectly good hold. A flat body with nothing to hold now stands up, if it has the room, and
     * looks again.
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
     * half on the diagonal, and the body may be most of a block from the hold it last counted as reached - so 2.5; the
     * failures this guards against were three blocks and more.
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

    /** Ticks the vault's outward swing is held: YautjaClimb's VAULT_TICKS. */
    private static final int VAULT_TICKS = 4;

    /** The vault's lift, blocks per tick: YautjaClimb's VAULT_UP. */
    private static final double VAULT_UP = 0.5;

    /** The vault's swing out from the wall, blocks per tick: YautjaClimb's VAULT_OUT. */
    private static final double VAULT_OUT = 0.3;

    /** The thickest lip a vault goes round, in blocks: anything deeper is a roof, left to the route. */
    private static final int VAULT_MAX_LIP = 2;

    /** Vaults at about the same spot within this many ticks count as one repeating attempt. */
    private static final long VAULT_REPEAT_TICKS = 200L;

    /** Vaults in a row at one spot before the lip is left to the route. */
    private static final int MAX_VAULTS = 3;

    /**
     * {@return true when it vaulted (this tick's movement is done)} - see the note in climbToward. Only from a wall
     * hold, only when the route wants the body up (the waypoint at least half a block above), only when the head is
     * already against something, only for a lip at most {@value #VAULT_MAX_LIP} blocks thick, and only when the swing
     * out and up is open air all the way - the yautja's "only hop a lip the hop can clear".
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

        // The swing: out a block and up past the lip's top must be open air for the whole body - at its FULL width,
        // which it gets back the moment it lets go. Straight out from the held wall first; then the other three ways.
        // ⚠ [tester video] in an inside corner under the temple's ledge the wall it holds is not the one the ledge juts
        // from: straight out from its own wall is still under the ledge, and the open air is to one side.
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
        // leave that lip to the route (its way round, or its stall handling) instead of bouncing off it for ever.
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

        // The route it was following led into the lip; plan again from the far side - ⚠ Nov 11: once it is THERE. Asked
        // for at the moment of the vault, the new route was planned from a body in mid-swing, and the hold it then took
        // was not where that route began: [log, 0.3.12r] "grabbed the wall" and, a block later, "lost its grip", 84
        // times in one session. The route is asked for when it next takes hold, or lands.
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
     * {@return the nearest gripping face within reach of the body, or null}
     * <p>
     * One pass over the blocks around the box measures, for each side and the ceiling, the smallest gap to any
     * collision box overlapping that side's probe. Liquids and blocks in {@code blib:pathfinding/unclimbable} never
     * grip, and the floor below never does - standing on it is not climbing.
     * </p>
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
        // Nov 10 - and whether that face is squarely beside the body, or only reached round one of its corners.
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

                    // (review pass) and not held by a mob that passes straight through it (the planner agrees).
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

            // 🚨 Nov 10 - THE FACE SQUARELY BESIDE THE BODY FIRST. [tester] "climbing animations not matching the block
            // face they are climbing ... climbing on air next to the block they scale", and still "misaligned" once the
            // climbing itself worked. A side probe reaches round the body's corners (it has to, to hold on while going
            // round the end of a wall), so a block DIAGONAL to the body counted as a face to hold exactly like one
            // squarely beside it - and the body is drawn flat against whichever face it holds. Beside a pier or in a
            // bay
            // that was often the diagonal one: drawn against the open air next to the block, turned to a face it was
            // not on. A wall only reached round a corner now loses to any wall the body is squarely against; it is
            // still held when it is the only wall there is (and it is not traded for a ceiling: rounding the end of a
            // wall under an overhang must not flip the body onto the overhang).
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
