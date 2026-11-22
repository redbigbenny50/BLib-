package com.blib.api.common.pathfinding.v1.movement;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import com.blib.api.common.pathfinding.v1.node.PathNode;

/**
 * Nov 9 - one mob's wall and ceiling climbing state: whether it holds a surface, which way that surface faces, how far
 * the body sits off it, and where it is in a mantle. The server owns it; the parts a renderer needs are synced through
 * entity data (see {@link Sync}) and kept with their previous-tick values on the client for interpolation.
 * <p>
 * Read it on the client with {@link #isAttached()}, {@link #getUp(float)}, {@link #getForward(float)},
 * {@link #getSurfaceDistance(float)}, {@link #getMantlePhase()} and {@link #getMantleProgress()}. On the server,
 * {@link #consumeLanding()} reports once when a mob that let go of a wall touches the ground - the moment for a land
 * animation.
 * </p>
 */
public final class SurfaceClimbState {

    /** No mantle in progress. */
    public static final int MANTLE_NONE = -1;

    /** Mantle phase 0: the grab - swinging out to the hang point under the lip. */
    public static final int MANTLE_GRAB = 0;

    /** Mantle phase 1: the hang and pull - rising beside the lip's outer face. */
    public static final int MANTLE_PULL = 1;

    /** Mantle phase 2: the vault - stepping onto the top of the lip. */
    public static final int MANTLE_VAULT = 2;

    private static final byte FLAG_ATTACHED = 1;

    /**
     * Nov 9 - the body is lying flat (its crawl height): under a ceiling, or slipping off a wall into a low opening.
     */
    private static final byte FLAG_FLAT = 2;

    /** Changes smaller than this are not re-sent, so a body resting on one wall sends nothing. */
    private static final float SYNC_EPSILON = 0.01f;

    private final Mob mob;

    private final Sync sync;

    // ---------------------------------------------------------------- server

    boolean attached;

    /** Ticks left before gravity returns after the grip is lost: bridges seams and corners. */
    int graceTicks;

    /** Ticks before the mob may grab a wall again after letting go, so it never re-grabs one it is falling past. */
    int reattachCooldown;

    /** The game time this mob was last moved along a climb by its path, or a hold tick counts instead. */
    long lastDriveGameTime = Long.MIN_VALUE;

    /** Ticks spent holding still on a surface with nothing moving it. */
    int holdTicks;

    /** The no-gravity flag the mob had before it grabbed, put back when it lets go. */
    boolean noGravityBeforeAttach;

    /** True from letting go in the air until touching the ground. */
    boolean droppingFromClimb;

    /** Set on the tick a dropping mob touches the ground; cleared when read. */
    boolean landedFromClimb;

    int mantlePhase = MANTLE_NONE;

    int mantleTicks;

    @Nullable
    PathNode mantleNode;

    /** The mantle node last completed, so reaching its landing never starts the same mantle again. */
    @Nullable
    PathNode completedMantleNode;

    /** Nov 10 - the ledge last reported as stepped across, so the climb log names each ledge once. */
    @Nullable
    PathNode bridgeLoggedNode;

    /** Whether the route this mob last climbed by allowed ceilings; used while it holds on between moves. */
    boolean ceilingsAllowed;

    /**
     * Whether this mob can lie flat (its route planner has a crawl), so it hangs from ceilings with its crawl height.
     */
    boolean flatCapable;

    /**
     * Nov 13 - how tall this mob's body is lying flat, in blocks, for the sums done before it has lain flat (after, its
     * own box says). 0 until its route is first driven: then PathSurfaceConfig.flatHeight, or just under one block.
     */
    double flatBodyHeight;

    /**
     * Nov 10 - the waypoint the body was last moved toward, kept moving toward between the ticks its route is driven -
     * the way a walking mob's MoveControl keeps walking to its wanted position. Null when there is none.
     */
    @org.jetbrains.annotations.Nullable
    Vec3 coastWaypoint;

    /** The speed it was being moved at, in blocks per tick. */
    double coastSpeed;

    /** Whether that waypoint is a hold on a wall or ceiling. */
    boolean coastSurface;

    /** Whether that waypoint is a crawl-height opening off the wall. */
    boolean coastIntoCrawlSpace;

    /** Nov 10 - where the body was on the last tick it was moved along a climb, to notice it is wedged. */
    @org.jetbrains.annotations.Nullable
    Vec3 lastClimbPosition;

    /** Consecutive driven ticks the body has not actually moved. */
    int wedgedTicks;

    /** Nov 10 - times it eased off the face at (about) the same spot without getting past; three is a stall. */
    int unwedgeTries;

    /** Where the last unwedge happened. */
    @org.jetbrains.annotations.Nullable
    Vec3 unwedgePosition;

    /** Nov 10 - the crest hop: ticks left of the push onto the top, and the landing it is pushing toward. */
    int crestHopTicks;

    /** The point on top the crest hop is carrying the body to. */
    @org.jetbrains.annotations.Nullable
    Vec3 crestHopLanding;

    /** Where and when the last crest hop was made, and how many in a row at about that spot. */
    @org.jetbrains.annotations.Nullable
    Vec3 lastCrestHopPosition;

    /** Game time of the last crest hop. */
    long lastCrestHopTime;

    /** Crest hops in a row at about the same spot. */
    int crestHopRepeats;

    /**
     * Nov 12 - ticks left of a pass through a railing (SurfaceClimbController.tryPassRailing); 0 when there is none.
     */
    int railingPassTicks;

    /** How many ticks that pass was given in all. */
    int railingPassTotal;

    /** Where the pass began and where it ends. */
    @org.jetbrains.annotations.Nullable
    Vec3 railingPassFrom;

    @org.jetbrains.annotations.Nullable
    Vec3 railingPassTo;

    /** Whether the pass ends at a hold on the far side (it stays attached) or on a floor (it lets go). */
    boolean railingPassToHold;

    /** The mob's own no-collision flag as it was before the pass, put back when it ends. */
    boolean railingPassNoPhysicsBefore;

    /** Nov 12 - where the last hop or vault was aimed, so only hops at the SAME top count toward "keeps failing". */
    @org.jetbrains.annotations.Nullable
    Vec3 lastCrestHopLanding;

    /** Nov 10 - consecutive ticks the grip has asked for the other body shape (flat or upright); see applyShape. */
    int shapeChangeTicks;

    /** Nov 10 - the waypoint a stalled climb could not get to, for its route to avoid; cleared once handled. */
    @org.jetbrains.annotations.Nullable
    Vec3 stalledWaypoint;

    /** Where and when the last stall was, and how many in a row at about that spot. */
    @org.jetbrains.annotations.Nullable
    Vec3 lastStallPosition;

    /** Game time of the last stall. */
    long lastStallTime;

    /** Stalls in a row at about the same spot. */
    int stallRepeats;

    /**
     * Nov 10 - the waypoint a stall was last handed to the route for, and when: not pushed at again while it re-plans.
     */
    @org.jetbrains.annotations.Nullable
    Vec3 handedOffWaypoint;

    /** Game time the stall was handed to the route. */
    long handedOffTime;

    /**
     * {@return whether the body is in the middle of hopping over the top of a climb, or vaulting out round a lip}
     * Server side. A mob should not be shoved by others while it is: a push mid-hop is what knocks it back off the edge
     * it is landing on.
     */
    public boolean isCrestHopping() {
        return crestHopTicks > 0 || vaultTicks > 0;
    }

    /** Nov 10 - the lip vault (see SurfaceClimbController#tryVault): ticks left of its outward swing. */
    int vaultTicks;

    /** The vault's outward push, blocks per tick, held while it swings out and up. */
    Vec3 vaultPush = Vec3.ZERO;

    /**
     * Nov 11 - where the body was when it last got somewhere (half a block from the spot before), and for how long
     * since.
     */
    @org.jetbrains.annotations.Nullable
    Vec3 progressAnchor;

    /** See {@link #progressAnchor}. */
    int noProgressTicks;

    /**
     * Nov 11 - ticks left of heading straight for the next hold's middle after being wedged, instead of along the face.
     */
    int straightTicks;

    /** Nov 11 - a vault is owed a fresh route: asked for when the body next takes hold or lands, not in mid-air. */
    boolean replanAfterVault;

    /** Nov 11 - game time a route out of step with the body last made it ask for a new one. */
    long lastOutOfStepReplanTime;

    /** Where and when the last vault was, and how many in a row at about that spot. */
    @org.jetbrains.annotations.Nullable
    Vec3 lastVaultPosition;

    /** Game time of the last vault. */
    long lastVaultTime;

    /** Vaults in a row at about the same spot. */
    int vaultRepeats;

    /**
     * {@return whether the body is on a wall or ceiling, or in the air having just left one} (a hop over the top, a
     * drop, a fall) and has not landed yet. Server side. Turns false the tick it lands.
     */
    public boolean isOnOrJustOffASurface() {
        return attached || crestHopTicks > 0 || vaultTicks > 0 || droppingFromClimb;
    }

    Vec3 mantleHang = Vec3.ZERO;

    Vec3 mantleLanding = Vec3.ZERO;

    double mantlePhaseStartDistance = 1.0;

    Vec3 up = new Vec3(0.0, 1.0, 0.0);

    // ---------------------------------------------------------------- client interpolation

    private final Vector3f previousUp = new Vector3f(0.0f, 1.0f, 0.0f);

    private final Vector3f previousForward = new Vector3f(0.0f, 0.0f, 1.0f);

    private float previousSurfaceDistance;

    /**
     * Creates the state for one mob.
     *
     * @param mob  the climbing mob
     * @param sync the synced data accessors its class defined with {@link Sync#define}
     */
    public SurfaceClimbState(Mob mob, Sync sync) {
        this.mob = mob;
        this.sync = sync;
    }

    // ---------------------------------------------------------------- public read side

    /** {@return whether the mob is holding a wall or ceiling (or mid-mantle) now} Synced. */
    public boolean isAttached() {
        return (mob.getEntityData().get(sync.flags()) & FLAG_ATTACHED) != 0;
    }

    /**
     * {@return the direction away from the surface held, interpolated} World up when not attached; a horizontal vector
     * on a wall; world down on a ceiling.
     *
     * @param partialTick the render partial tick
     */
    public Vec3 getUp(float partialTick) {
        if (eased) {
            return lerp(easedPreviousUp, easedUp, partialTick);
        }

        return lerp(previousUp, mob.getEntityData().get(sync.up()), partialTick);
    }

    /**
     * {@return the direction the body is moving along the surface, interpolated}
     *
     * @param partialTick the render partial tick
     */
    public Vec3 getForward(float partialTick) {
        if (eased) {
            return lerp(easedPreviousForward, easedForward, partialTick);
        }

        return lerp(previousForward, mob.getEntityData().get(sync.forward()), partialTick);
    }

    // ---------------------------------------------------------------- eased orientation

    /**
     * 🚨 Nov 13 - THE BODY TURNS, IT DOES NOT SNAP. [video, the pit] a drone on a stepped wall upright at 22.0 s,
     * leaning at 22.3, twisted at 23.0, turned again at 24.3: the whole model swinging round as it climbed.
     * <p>
     * A climbing body is drawn by two directions: away from the face it holds, and the way it is going along it. Both
     * were taken as they are this tick, eased only from last tick's - one twentieth of a second. On a stepped wall the
     * face held changes every block and the way along it changes at every ledge, so the model was thrown to a new
     * facing twenty times a second.
     * </p>
     * <p>
     * Both now ease toward where they should be over several ticks: the face direction by a share of the difference
     * each tick; the way along it by turning in the plane of the face, so going from "up" to "down" the wall the body
     * turns round rather than flipping through itself. Kept on BOTH sides, stepped once a tick, because the limb
     * hitboxes on the server use this same placement and must sit where the body is drawn. From the moment it takes
     * hold it starts at the true directions - nothing is eased in from whatever it held last.
     * </p>
     */
    private final Vector3f easedUp = new Vector3f(0.0f, 1.0f, 0.0f);

    private final Vector3f easedForward = new Vector3f(0.0f, 0.0f, 1.0f);

    private final Vector3f easedPreviousUp = new Vector3f(0.0f, 1.0f, 0.0f);

    private final Vector3f easedPreviousForward = new Vector3f(0.0f, 0.0f, 1.0f);

    /** Whether the eased directions are in use: from the first tick attached until it lets go. */
    private boolean eased;

    /** The share of the way to the true face direction covered each tick: most of a turn in a quarter of a second. */
    private static final float EASE_UP_SHARE = 0.35f;

    /**
     * The share of the turn to the true direction of travel made each tick: a little slower, so a one-block sidestep on
     * the way up a wall leans the body rather than swinging it right round and back.
     */
    private static final float EASE_FORWARD_SHARE = 0.22f;

    /** Steps the eased directions. Once per tick, on both sides. */
    void easeOrientation() {
        if (!isAttached()) {
            eased = false;
            return;
        }

        var up = mob.getEntityData().get(sync.up());
        var forward = mob.getEntityData().get(sync.forward());

        if (!eased) {
            easedUp.set(up);
            easedForward.set(forward);
            easedPreviousUp.set(up);
            easedPreviousForward.set(forward);
            eased = true;
            return;
        }

        easedPreviousUp.set(easedUp);
        easedPreviousForward.set(easedForward);

        // The face direction: straight toward the true one. Two faces exactly opposite pass through nothing half way;
        // there it simply takes the true one.
        easedUp.lerp(up, EASE_UP_SHARE);

        if (easedUp.lengthSquared() < 0.04f) {
            easedUp.set(up);
        }

        turnInPlane(easedForward, forward, easedUp, EASE_FORWARD_SHARE);
    }

    /** Turns {@code value} toward {@code target} by this share of the angle between them, about {@code axis}. */
    private static void turnInPlane(Vector3f value, Vector3f target, Vector3f axis, float share) {
        var axisLength = axis.length();

        if (axisLength < 1.0E-4f) {
            value.set(target);
            return;
        }

        var ax = axis.x() / axisLength;
        var ay = axis.y() / axisLength;
        var az = axis.z() / axisLength;
        // Both directions with the part along the axis taken out: what is left lies in the face.
        var valueAlong = value.x() * ax + value.y() * ay + value.z() * az;
        var vx = value.x() - ax * valueAlong;
        var vy = value.y() - ay * valueAlong;
        var vz = value.z() - az * valueAlong;
        var targetAlong = target.x() * ax + target.y() * ay + target.z() * az;
        var tx = target.x() - ax * targetAlong;
        var ty = target.y() - ay * targetAlong;
        var tz = target.z() - az * targetAlong;
        var valueLength = (float) Math.sqrt(vx * vx + vy * vy + vz * vz);
        var targetLength = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);

        if (valueLength < 1.0E-4f || targetLength < 1.0E-4f) {
            value.set(target);
            return;
        }

        vx /= valueLength;
        vy /= valueLength;
        vz /= valueLength;
        tx /= targetLength;
        ty /= targetLength;
        tz /= targetLength;
        // The signed angle from one to the other about the axis, and a share of it.
        var cross = ax * (vy * tz - vz * ty) + ay * (vz * tx - vx * tz) + az * (vx * ty - vy * tx);
        var dot = vx * tx + vy * ty + vz * tz;
        var angle = (float) Math.atan2(cross, dot) * share;
        var cos = (float) Math.cos(angle);
        var sin = (float) Math.sin(angle);
        // Rodrigues, for a vector already at right angles to the axis: v cos + (axis x v) sin.
        value.set(
            vx * cos + (ay * vz - az * vy) * sin,
            vy * cos + (az * vx - ax * vz) * sin,
            vz * cos + (ax * vy - ay * vx) * sin
        );
    }

    /**
     * {@return how far the body box sits off the surface, in blocks, interpolated} A renderer presses the model onto
     * the wall by this much instead of drawing it floating at the box centre.
     *
     * @param partialTick the render partial tick
     */
    public float getSurfaceDistance(float partialTick) {
        var current = mob.getEntityData().get(sync.surfaceDistance());

        return previousSurfaceDistance + (current - previousSurfaceDistance) * partialTick;
    }

    /**
     * {@return whether the climbing body is lying flat} Nov 9 - the slim climbing box: under a ceiling, or moving off a
     * wall into a crawl-height opening, a mob that can crawl takes its crawl height instead of its standing height. A
     * mob's dimensions code reads this (with {@link #isAttached()}) to shrink its box; BLib refreshes the box on both
     * sides when it changes. Synced.
     */
    public boolean isFlat() {
        return (mob.getEntityData().get(sync.flags()) & FLAG_FLAT) != 0;
    }

    /** {@return whether the held surface is a ceiling} */
    public boolean isOnCeiling() {
        return isAttached() && mob.getEntityData().get(sync.up()).y() < -0.5f;
    }

    /**
     * {@return the mantle phase ({@link #MANTLE_GRAB}, {@link #MANTLE_PULL}, {@link #MANTLE_VAULT}) or
     * {@link #MANTLE_NONE}}
     */
    public int getMantlePhase() {
        return mob.getEntityData().get(sync.mantlePhase()) - 1;
    }

    /** {@return how far through the current mantle phase the body is, 0 to 1} */
    public float getMantleProgress() {
        return mob.getEntityData().get(sync.mantleProgress());
    }

    /**
     * {@return true once, on the tick a mob that let go of a wall or ceiling touches the ground} Server side; for the
     * land (or rise) animation.
     */
    public boolean consumeLanding() {
        var landed = landedFromClimb;
        landedFromClimb = false;

        return landed;
    }

    // ---------------------------------------------------------------- server write side

    void setAttachedSynced(boolean value) {
        var flags = mob.getEntityData().get(sync.flags());
        var updated = (byte) (value ? flags | FLAG_ATTACHED : flags & ~FLAG_ATTACHED);

        if (updated != flags) {
            mob.getEntityData().set(sync.flags(), updated);
        }
    }

    void setFlatSynced(boolean value) {
        var flags = mob.getEntityData().get(sync.flags());
        var updated = (byte) (value ? flags | FLAG_FLAT : flags & ~FLAG_FLAT);

        if (updated != flags) {
            mob.getEntityData().set(sync.flags(), updated);
        }
    }

    void setOrientationSynced(Vec3 newUp, Vec3 newForward, double distance) {
        up = newUp;
        setVectorIfChanged(sync.up(), newUp);
        setVectorIfChanged(sync.forward(), newForward);

        var current = mob.getEntityData().get(sync.surfaceDistance());

        if (Math.abs(current - (float) distance) > SYNC_EPSILON) {
            mob.getEntityData().set(sync.surfaceDistance(), (float) distance);
        }
    }

    void resetOrientationSynced() {
        setOrientationSynced(new Vec3(0.0, 1.0, 0.0), Vec3.directionFromRotation(0.0f, mob.getYRot()), 0.0);
    }

    void setMantleSynced(int phase, float progress) {
        var phaseByte = (byte) (phase + 1);

        if (mob.getEntityData().get(sync.mantlePhase()) != phaseByte) {
            mob.getEntityData().set(sync.mantlePhase(), phaseByte);
        }

        var current = mob.getEntityData().get(sync.mantleProgress());

        if (Math.abs(current - progress) > SYNC_EPSILON || (progress == 0.0f) != (current == 0.0f)) {
            mob.getEntityData().set(sync.mantleProgress(), progress);
        }
    }

    boolean isMantling() {
        return mantlePhase != MANTLE_NONE;
    }

    void beginMantle(PathNode node, Vec3 hang, Vec3 landing) {
        mantleNode = node;
        mantleHang = hang;
        mantleLanding = landing;
        mantlePhase = MANTLE_GRAB;
        mantleTicks = 0;
        mantlePhaseStartDistance = Math.max(0.25, mob.position().distanceTo(hang));
        setMantleSynced(MANTLE_GRAB, 0.0f);
    }

    void endMantle() {
        mantleNode = null;
        mantlePhase = MANTLE_NONE;
        mantleTicks = 0;
        setMantleSynced(MANTLE_NONE, 0.0f);
    }

    /** Client: the box shape last seen, so a change refreshes the client's box too. */
    private byte clientShapeFlags;

    /** Client: keeps last tick's synced values for interpolation. Called once per client tick. */
    void clientTick() {
        easeOrientation();

        // The server refreshes its own box when the shape changes; the client's box follows the synced flags here, one
        // check per tick, so collision prediction and hit tests on this side match.
        var shape = (byte) (mob.getEntityData().get(sync.flags()) & (FLAG_ATTACHED | FLAG_FLAT));

        if (shape != clientShapeFlags) {
            clientShapeFlags = shape;
            mob.refreshDimensions();
        }

        // ⚠ No allocation per tick: every xenomorph in view runs this every client tick, climbing or not. The previous
        // values are copied in place, and skipped entirely once a body that is not climbing has settled.
        if ((shape & FLAG_ATTACHED) == 0 && previousSettled) {
            return;
        }

        var up = mob.getEntityData().get(sync.up());
        var forward = mob.getEntityData().get(sync.forward());
        var distance = mob.getEntityData().get(sync.surfaceDistance());
        previousSettled = (shape & FLAG_ATTACHED) == 0 && previousUp.equals(up) && previousForward.equals(forward)
            && previousSurfaceDistance == distance;
        previousUp.set(up);
        previousForward.set(forward);
        previousSurfaceDistance = distance;
    }

    /** Client: the previous-tick values already equal the current ones for a body that is not climbing. */
    private boolean previousSettled;

    private void setVectorIfChanged(EntityDataAccessor<Vector3f> accessor, Vec3 value) {
        var current = mob.getEntityData().get(accessor);
        var x = (float) value.x;
        var y = (float) value.y;
        var z = (float) value.z;

        if (
            Math.abs(current.x() - x) > SYNC_EPSILON
                || Math.abs(current.y() - y) > SYNC_EPSILON
                || Math.abs(current.z() - z) > SYNC_EPSILON
        ) {
            mob.getEntityData().set(accessor, new Vector3f(x, y, z));
        }
    }

    private static Vec3 lerp(Vector3f from, Vector3f to, float t) {
        return new Vec3(
            from.x() + (to.x() - from.x()) * t,
            from.y() + (to.y() - from.y()) * t,
            from.z() + (to.z() - from.z()) * t
        );
    }

    /**
     * The synced entity data a climbing mob's class defines once, in a static field, and registers in its
     * {@code defineSynchedData}.
     *
     * @param flags           attached flag
     * @param up              the direction away from the held surface
     * @param forward         the direction of travel along it
     * @param surfaceDistance how far the box sits off it
     * @param mantlePhase     the mantle phase plus one (0 = none)
     * @param mantleProgress  progress through the mantle phase
     */
    public record Sync(
        EntityDataAccessor<Byte> flags,
        EntityDataAccessor<Vector3f> up,
        EntityDataAccessor<Vector3f> forward,
        EntityDataAccessor<Float> surfaceDistance,
        EntityDataAccessor<Byte> mantlePhase,
        EntityDataAccessor<Float> mantleProgress
    ) {

        /**
         * Defines the accessors for one entity class. Call exactly once per class, from a static field initializer.
         *
         * @param type the entity class
         * @return the accessors
         */
        public static Sync define(Class<? extends Entity> type) {
            return new Sync(
                SynchedEntityData.defineId(type, EntityDataSerializers.BYTE),
                SynchedEntityData.defineId(type, EntityDataSerializers.VECTOR3),
                SynchedEntityData.defineId(type, EntityDataSerializers.VECTOR3),
                SynchedEntityData.defineId(type, EntityDataSerializers.FLOAT),
                SynchedEntityData.defineId(type, EntityDataSerializers.BYTE),
                SynchedEntityData.defineId(type, EntityDataSerializers.FLOAT)
            );
        }

        /**
         * Registers the default values. Call from the entity's {@code defineSynchedData}.
         *
         * @param builder the entity's synced data builder
         */
        public void defineDefaults(SynchedEntityData.Builder builder) {
            builder.define(flags, (byte) 0);
            builder.define(up, new Vector3f(0.0f, 1.0f, 0.0f));
            builder.define(forward, new Vector3f(0.0f, 0.0f, 1.0f));
            builder.define(surfaceDistance, 0.0f);
            builder.define(mantlePhase, (byte) 0);
            builder.define(mantleProgress, 0.0f);
        }
    }
}
