package com.blib.api.client.animation.v1.pose.locomotion;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

import com.blib.api.client.animation.v1.pose.AzBoneChain;
import com.blib.api.client.animation.v1.pose.AzEntityModelSpace;
import com.blib.api.client.animation.v1.pose.AzPoseContext;
import com.blib.api.client.animation.v1.pose.AzPoseModifier;
import com.blib.api.client.animation.v1.pose.ik.AzIkEffector;
import com.blib.api.client.animation.v1.pose.ik.AzIkSolver;
import com.blib.api.client.animation.v1.pose.ik.AzIkSolvers;
import com.blib.api.client.animation.v1.pose.ik.AzLimbEnd;
import com.blib.api.client.animation.v1.pose.ik.AzLimbIk;
import com.blib.api.common.block.v1.facade.FacadeBlock;
import com.blib.api.common.block.v1.facade.FacadeGeometry;
import com.blib.api.common.pathfinding.v1.movement.SurfaceClimbDebug;
import com.blib.api.common.pathfinding.v1.movement.SurfaceClimbPose;
import com.blib.mod.BLib;

/**
 * Nov 10 - PLANTED FEET: procedural stepping for legged mobs, after TheCymaera's procedural walking (the
 * "minecraft-spider" project, whose licence allows use with credit appreciated). [stated] "the procedural walking
 * allows limbs to actually step onto blocks and uneven surfaces more accurate."
 * <p>
 * <b>What it does.</b> Each foot is pinned to a point in the world - on the real block surface under it, or on the wall
 * or ceiling face while the mob climbs - and stays there while the body moves on. A leg lifts only when its foot has
 * fallen too far behind the spot it would rest at, and steps in an arc to a spot ahead along the direction of travel.
 * Legs move in two alternating sets, so the body always stands on half of them. Each leg is then solved onto its foot
 * with the pose system's IK, so the clip's own leg swing is replaced while this runs and everything else about the clip
 * (body, tail, head) plays untouched.
 * </p>
 * <p>
 * <b>Where the ground is.</b> Searched along the body's own "down": straight down when standing, into the face when the
 * mob clings to a wall or ceiling ({@link SurfaceClimbPose}). The same model-to-world placement the renderer uses.
 * </p>
 * <p>
 * <b>Control.</b> Its weight is the animator's to set, per mob, like any pose modifier: fade it in while walking or
 * climbing and out for leaps, grabs and death clips, and the legs blend between the clip and the planted pose.
 * </p>
 * <p>
 * <b>Cost.</b> Client only. A mob further than {@link Builder#maxDistance} from the camera keeps its clip legs and does
 * no work. Ground searches run once per leg per game tick, not per frame.
 * </p>
 * <p>
 * <b>Nov 13 - limbs that rest where the CLIP puts them</b> ({@link Builder#restFromClip}). A facehugger's legs rest
 * where its bind pose has them, whatever it is doing. A xenomorph's do not: upright its feet are under its hips; prone
 * - crawling, or holding a wall or ceiling - its body lies along the surface and its hands and feet are out beside it,
 * which is nothing like its bind pose. In this mode a limb's rest spot is where the playing clip has its tip, with the
 * clip's swing taken out, so it follows the posture by itself; the surface is searched for under that spot; and the tip
 * is held as far off the surface as the clip holds it at its lowest (a wrist is not planted IN the wall for the palm to
 * reach it).
 * </p>
 * <p>
 * <b>Nov 13 - seeing where a limb is planted.</b> [stated] "add into the diag command we made for the pathfinding check
 * to see where the planted point is in relation to the block its against". While {@code /blib debug climbing} is on
 * (SurfaceClimbDebug) every planted limb in range is marked and logged - see {@link #debugLimb}.
 * </p>
 * <p>
 * 🚨 <b>Nov 20 - "THE PROCEDURAL CLIMBING ... ITS WONKY".</b> [tester clips, Nov 15: drones walking and climbing with
 * planted feet on - legs as long straight poles reaching far below and behind the body.] Every fault below was measured
 * on the drone's own model and clips before it was changed (the figures are in climb_regression_ledger.txt, section
 * 20). All of them are in this class or its solver, so every mob that uses it gets the cure.
 * </p>
 * <ol>
 * <li><b>The rest spot swung with the clip.</b> It was each limb's own clip tip, eased over a few ticks - which does
 * not average a stride, it trails behind it. Walking, each foot's "resting" spot swung 0.67 of a block back and forth,
 * left and right feet opposite, against a step trigger of 0.35: steps were set off by the clip's swing, not by the
 * body's travel, half of them backwards. NOW the rest spot is the middle of the limb and its mirror twin (left foot
 * with right foot, left hand with right hand): they swing opposite ways, so their middle stands still - 0.02.</li>
 * <li><b>A planted foot rose and sank.</b> The height it was held off the ground was that same eased tip height, so it
 * followed the clip's foot lift: up to a quarter of a block, while "planted". NOW it is the lowest the pair's tips come
 * - the clip's own standing height - and does not move.</li>
 * <li><b>Nothing knew how long a leg is.</b> A foot stayed planted, and was planted, wherever the search found a
 * surface: a block down past a ledge, on the floor a body had just stepped up from or leapt off. The solver then
 * straightened the leg into a pole and still fell short. NOW every foothold is tested against the limb's reach
 * (AzLimbIk.maxReach): a foot lets go the moment its hold goes out of reach, lands only where the leg will reach at the
 * moment it lands, looks for a hold nearer the body's middle when its own spot has none (the edge of a ledge), and with
 * no hold in reach hangs as the clip has it until there is one.</li>
 * <li><b>Feet landed behind the body.</b> A step aimed at most 0.8 of the trigger distance ahead of where the rest spot
 * WAS when the foot lifted. At a run the body covers a block in the time of one step, so a foot landed half a block
 * behind its spot and at once needed to step again: 0.5 to 1.8 blocks behind, the leg unable to reach its own foot
 * 44-75% of the time. NOW a step lands where the rest spot WILL be when the foot comes down, plus the lead; a step
 * never takes longer than the other set of legs can wait; and from a standing start one set goes early, so the two sets
 * alternate instead of hopping together.</li>
 * <li><b>The speed was unknown on the first frame.</b> It was worked out from the last frame's position, so every time
 * the feet came back on (after each jump or fall) they started from "standing still" and were left behind. NOW it is
 * the mob's own movement over its last tick, known from the first frame.</li>
 * <li><b>The solver did not know what a leg looks like.</b> CCD, see {@link AzLimbIk}: knee and hock wandering half a
 * block with the foot held still, joints opened dead straight on flat ground. NOW rest-from-clip limbs are solved by
 * AzLimbIk: the model's own bend, shared between the joints, never a straight pole, knee or elbow held toward where the
 * clip keeps it on average. Bind-pose limbs (the facehugger) keep CCD, which suits their many-jointed legs - with the
 * reach rule above.</li>
 * <li><b>The foot and the hand flapped.</b> They hang off the last bone of the limb and kept playing the clip: the walk
 * clip turns the foot through 97 degrees a stride, the crawl clip the hand through 78 - on a limb that was standing
 * still. NOW a limb can name its end bone ({@link Builder#endBone}), which is held at the attitude the clip gives it
 * while that limb is the one on the ground.</li>
 * <li><b>(later the same day) The hands were IN the wall.</b> [tester clips after the items above went in] "the hands
 * ... mostly phasing into the block they climb, making it look like they're ascending mostly with their arms instead of
 * appearing to grip onto the actual block". A limb was planted by one point - the palm point - put on the block's face;
 * the hand and its claws hang past that point, angled into the wall as the crawl clip carries them. Measured on the
 * drone: claw tips 0.15 to 0.24 of a block inside the wall. And the fingers and toes still played the clip on a planted
 * limb (the walk clip curls two toes through 80 degrees a stride). NOW, for a limb with an end bone
 * ({@link AzLimbEnd}): the digits are held as the clip has them on the ground, and the limb is raised or lowered until
 * the lowest real corner of its last bone, hand and claws is ON the face - measured from the model's own cubes every
 * frame, so it holds for any hand, any attitude and any caste with nothing to tune.</li>
 * <li><b>(and after testing that) "a bit too high ... lower it a bit more so the claws dig in a bit but dont completely
 * swallow the hand".</b> NOW the tips - the claws, the toes: the bones at the very ends - may sink a set bite into the
 * surface ({@link Builder#clawBite}), while the fingers, the hand and the limb itself are held at the face (allowed
 * {@link #REST_BITE_SHARE} of the bite, a press, not a sinking).</li>
 * </ol>
 * <p>
 * 🚨 <b>Nov 21 - REACHES.</b> [tester, clips of Nov 20, drones on a wall] "They appear to be rather stubby when it
 * comes to returning back down to the block they climb ... it kinda looks like a pitter patter rather than a actual
 * climbing motion when it comes to the movement of their arms reaching up to grasp and pull themselves in fluid
 * motions". Run on the drone's crawl clip with the settings it had (one trigger distance for all four limbs, 0.4 at
 * speed): a hand came down 0.29 of a block ahead of the shoulder line with its arm at 61% of its length, held for 0.71
 * of a block of travel, and went again - 2.1 to 3.7 times a second - in a straight line at a steady speed. And the same
 * 0.4 was MORE than a leg can be left behind (0.37): at a middling speed three steps in four, the foot was not stepping
 * at its trigger at all, it was pulled off the wall at full stretch. What a limb can do depends on the limb. NOW:
 * </p>
 * <ul>
 * <li>a limb can have its OWN stride ({@link Builder#reach}): how far in front of its rest spot it comes down and how
 * far behind it lets go - a long way up and a short way down for an arm, what the knee can fold to and the leg can
 * stretch to for a leg. Such a limb is judged ALONG the way the body is going (how far behind, how far to the side)
 * instead of by plain distance, since it lands further ahead than it is ever left behind. Its own stride is for going
 * HEAD-FIRST, the way the limbs are built to reach: as the body's travel turns away from that the stride goes back to
 * the set's, and sliding sideways or backwards it is the set's entirely (a hand reaching 0.65 sideways lands under its
 * own shoulder or past its own length);</li>
 * <li>a step can take a larger share of the time a limb is planted ({@link Builder#stepShare});</li>
 * <li>and can ease out of its hold and into the next instead of moving at one speed ({@link Builder#smoothSteps}).</li>
 * </ul>
 * <p>
 * All three are off unless asked for: a set of limbs that asks for none of them steps exactly as before.
 * </p>
 *
 * @param <T> the animatable type
 */
public final class AzPlantedFeet<T extends LivingEntity> implements AzPoseModifier<T> {

    /** A step lands this share of the trigger distance ahead of the rest spot. */
    private static final float AHEAD_SHARE = 0.8f;

    /**
     * A step takes this share of the time a foot spends planted between steps (then clamped to the builder's range).
     */
    private static final float STEP_SHARE = 0.42f;

    /** A foot this many trigger distances from its spot steps at once, whatever the other set is doing. */
    private static final float URGENT = 2.2f;

    /** A planted foot is held out to the limb's whole comfortable reach; a foot lands only inside this share of it. */
    private static final double LAND_REACH = 0.95;

    /** How fast the held-off height may rise again, blocks a tick: slow, so a stride does not lift it. */
    private static final float CLEARANCE_RELEASE = 0.005f;

    /** A limb within this of the pair's lower tip (model blocks) is the one "on the ground" in the clip. */
    private static final float STANCE_BAND = 0.03f;

    /** A limb's end is left alone once its lowest point is within this of the surface, blocks. */
    private static final float CONTACT_SLACK = 0.004f;

    /** Of the bite the claws take, the share everything else at a limb's end may sink: a press on the surface. */
    private static final float REST_BITE_SHARE = 0.3f;

    /** The model's own "away from the surface" axis. */
    private static final Vector3f MODEL_UP = new Vector3f(0.0f, 1.0f, 0.0f);

    /** Mirror twins are told apart from other limbs by how near their mirrored bind tips are, blocks. */
    private static final float TWIN_DISTANCE = 0.5f;

    /**
     * Dec 2 - with {@link Builder#clipTimed}, a limb follows the clip's rhythm only while the clip has swung it this
     * recently, ticks. Past that (the idle clip while turning on the spot) it steps by distance, as before. Dec 4 - 64,
     * was 30: a walk clip slowed to the body's real speed keeps a foot down for up to 38 ticks, and at 30 the foot
     * dropped out of the clip's rhythm in the middle of every slow step.
     */
    private static final float CLIP_RHYTHM_TICKS = 64.0f;

    /** Dec 2 - the shortest and longest swing or stance of the clip that is believed, ticks. */
    private static final float CLIP_PHASE_MIN = 1.0f;

    private static final float CLIP_PHASE_MAX = 64.0f;

    /** Dec 2 - standing still, a foot this share of the trigger distance from its spot is tidied up (it was 0.35). */
    private static final float SETTLE_SHARE = 0.6f;

    private final Leg[] legs;

    private final float triggerDistance;

    private final float strideTicks;

    private final float maxTrigger;

    private final float stepHeight;

    private final float minStepTicks;

    private final float maxStepTicks;

    private final float stepShare;

    private final boolean smoothSteps;

    private final boolean clipTimed;

    private final float probeUp;

    private final float probeDown;

    private final double maxDistanceSqr;

    private final Predicate<T> active;

    private final boolean restFromClip;

    private final float restEaseTicks;

    private final float maxClearance;

    private final float clawBite;

    private final AzIkSolver solver = AzIkSolvers.ccd(12, 0.05f);

    private final Vector3f scratch = new Vector3f();

    private final Vector3f scratch2 = new Vector3f();

    private final Vector3f target = new Vector3f();

    private AzPlantedFeet(Builder<T> builder) {
        this.legs = builder.legs.toArray(new Leg[0]);
        this.triggerDistance = builder.triggerDistance;
        this.strideTicks = builder.strideTicks;
        this.maxTrigger = builder.strideTicks > 0.0f ? Math.max(builder.triggerDistance, builder.maxTrigger) : builder.triggerDistance;
        this.stepHeight = builder.stepHeight;
        this.minStepTicks = builder.minStepTicks;
        this.maxStepTicks = builder.maxStepTicks;
        this.stepShare = builder.stepShare;
        this.smoothSteps = builder.smoothSteps;
        this.clipTimed = builder.clipTimed;
        this.probeUp = builder.probeUp;
        this.probeDown = builder.probeDown;
        this.maxDistanceSqr = builder.maxDistance * builder.maxDistance;
        this.active = builder.active;
        this.restFromClip = builder.restFromClip;
        this.restEaseTicks = builder.restEaseTicks;
        this.maxClearance = builder.maxClearance;
        this.clawBite = builder.clawBite;
    }

    /**
     * Starts a planted-feet modifier.
     *
     * @param <T> the animatable type
     * @return a builder
     */
    public static <T extends LivingEntity> Builder<T> builder() {
        return new Builder<>();
    }

    @Override
    public void apply(AzPoseContext<T> pose) {
        var entity = pose.animatable();

        if (entity == null || !active.test(entity)) {
            return;
        }

        var camera = Minecraft.getInstance().gameRenderer.getMainCamera();

        if (camera.getPosition().distanceToSqr(entity.position()) > maxDistanceSqr) {
            return;
        }

        var state = pose.state(State::new);
        state.ensure(legs.length);
        var partialTick = pose.partialTick();
        var basis = Basis.of(entity, partialTick);
        var up = basis.y;
        var position = entity.getPosition(partialTick);
        var dt = Math.min(Math.max(pose.deltaTicks(), 0.0), 3.0);
        var gameTime = entity.level().getGameTime();
        var reset = pose.isDiscontinuous()
            || state.lastPosition == null
            || state.lastPosition.distanceToSqr(position) > 16.0;

        // Nov 20 - velocity along the surface, in blocks per tick: the mob's own movement over its last tick (the very
        // movement the renderer is easing it along), so it is right on the first frame too. It used to be the change in
        // position since the last frame, which is "standing still" every time the feet come back on.
        var moved = new Vec3(entity.getX() - entity.xo, entity.getY() - entity.yo, entity.getZ() - entity.zo);
        moved = moved.subtract(up.scale(moved.dot(up)));
        state.velocity = reset ? moved : state.velocity.lerp(moved, Math.min(1.0, dt * 0.5));
        state.lastPosition = position;
        var velocity = state.velocity;
        var speed = velocity.length();
        state.stillTicks = speed < 0.01 ? state.stillTicks + dt : 0.0;
        var moving = speed >= 0.005;
        var direction = moving ? velocity.scale(1.0 / speed) : Vec3.ZERO;

        // How far behind its spot a foot is left before it steps (longer strides at speed, if the builder asked), how
        // far ahead of the spot it lands, and how long a step takes: a share of the time a foot stays planted.
        var trigger = Math.min(maxTrigger, triggerDistance + (float) speed * strideTicks);
        // Nov 21 - each limb's own: a limb with its own reach uses that, shortened as the trigger distance is when the
        // mob is barely moving; any other limb uses the trigger distance, and lands AHEAD_SHARE of it ahead.
        var stride = trigger / maxTrigger;
        // ... and only as far as the body is going HEAD-FIRST (the model's own forward is -Z): all of it straight
        // ahead, half of it at 45 degrees, none of it sliding sideways, going backwards or standing.
        var headFirst = Math.max(0.0, -direction.dot(basis.z));
        var own = (float) Math.min(1.0, headFirst * headFirst);

        for (var i = 0; i < legs.length; i++) {
            var leg = legs[i];
            var foot = state.feet[i];
            foot.ownReach = leg.reachBehind > 0.0f;
            foot.reachShare = foot.ownReach ? own : 0.0f;
            foot.trigger = foot.ownReach ? trigger + (leg.reachBehind * stride - trigger) * own : trigger;
            foot.ahead = foot.ownReach
                ? trigger * AHEAD_SHARE + (leg.reachAhead * stride - trigger * AHEAD_SHARE) * own
                : trigger * AHEAD_SHARE;
            foot.wholeStep = (float) Math.max(
                minStepTicks,
                Math.min(maxStepTicks, stepShare * (foot.ahead + foot.trigger) / Math.max(speed, 1.0E-3))
            );
        }

        if (restFromClip && !state.paired) {
            state.paired = true;
            pairTwins(pose, state);
        }

        // 1. Every limb as the clip (or the bind pose) has it this frame: where its tip is, where its root is.
        for (var i = 0; i < legs.length; i++) {
            var leg = legs[i];
            var chain = state.chain(pose, i, leg, restFromClip);

            if (chain == null) {
                continue;
            }

            var foot = state.feet[i];

            if (restFromClip) {
                for (var j = 0; j < chain.size(); j++) {
                    var clip = chain.bone(j).animatedRotation();
                    chain.setRotation(j, clip.x(), clip.y(), clip.z());
                }

                var limb = Objects.requireNonNull(foot.limb);
                limb.tip(chain, foot.clipTip);
                chain.joint(Math.max(limb.firstFlex(), 0), foot.clipMid);

                if (foot.endIndex >= 0) {
                    chain.directionOnBone(foot.endIndex, 0.0f, 1.0f, 0.0f, foot.clipUp);
                    chain.directionOnBone(foot.endIndex, 0.0f, 0.0f, 1.0f, foot.clipBack);
                }

                chain.joint(0, foot.rootModel);
                // The limb at the model's own shape, hung from where the clip has its root: what it is solved from.
                limb.prepare(chain);
                foot.reach = limb.maxReach() * basis.scale;
            } else {
                for (var j = 0; j < chain.size(); j++) {
                    var bind = chain.bone(j).bindRotation();
                    chain.setRotation(j, bind.x(), bind.y(), bind.z());
                }

                leg.effector.position(chain, foot.clipTip);
                chain.joint(0, foot.rootModel);
                foot.reach = chainLength(chain, foot.clipTip) * 0.98f * basis.scale;
            }

            foot.sampled = true;
        }

        // ... and from that, where each limb RESTS and the surface there.
        var ease = (float) (1.0 - Math.pow(1.0 - 1.0 / restEaseTicks, dt));

        for (var i = 0; i < legs.length; i++) {
            var foot = state.feet[i];

            if (state.chains[i] == null || !foot.sampled) {
                continue;
            }

            if (restFromClip) {
                // Nov 20 - the middle of this limb and its mirror twin: the two swing opposite ways through a stride,
                // so their middle is the stride's centre and stands still. Height: the LOWER of the two - one of a
                // pair is always the one on the ground.
                var twin = foot.twin >= 0 && state.feet[foot.twin].sampled ? state.feet[foot.twin] : null;
                var tip = foot.clipTip;
                var mid = foot.clipMid;
                float restX;
                float restZ;
                float low;

                if (twin != null) {
                    restX = (tip.x() - twin.clipTip.x()) * 0.5f;
                    restZ = (tip.z() + twin.clipTip.z()) * 0.5f;
                    low = Math.min(tip.y(), twin.clipTip.y());
                    scratch.set(
                        (mid.x() - twin.clipMid.x()) * 0.5f,
                        (mid.y() + twin.clipMid.y()) * 0.5f,
                        (mid.z() + twin.clipMid.z()) * 0.5f
                    );
                } else {
                    restX = tip.x();
                    restZ = tip.z();
                    low = tip.y();
                    scratch.set(mid);
                }

                var stance = tip.y() <= low + STANCE_BAND;

                if (clipTimed) {
                    trackClipRhythm(foot, stance, dt, reset);
                }

                if (foot.end != null) {
                    // The fingers, toes and claws below the end bone: held as the clip has them on the ground.
                    foot.end.sample(stance, ease, reset || !foot.hasRest);
                }

                if (reset || !foot.hasRest) {
                    foot.restModel.set(restX, 0.0f, restZ);
                    foot.poleModel.set(scratch);
                    // From the surface up: the first frame may catch both tips mid-stride, and a foot that starts
                    // a little low is on the ground; one that starts high hovers.
                    foot.low = Math.min(low, 0.0f);

                    // The end bone's on-the-ground attitude, to start from. If this limb is mid-swing on this very
                    // frame its own attitude is the wrong one (a foot at toe-off points at the floor) - its twin is
                    // then the one on the ground, so the twin's attitude, mirrored, is used instead.
                    if (twin != null && twin.endIndex >= 0 && !stance) {
                        foot.holdUp.set(-twin.clipUp.x(), twin.clipUp.y(), twin.clipUp.z());
                        foot.holdBack.set(-twin.clipBack.x(), twin.clipBack.y(), twin.clipBack.z());
                    } else {
                        foot.holdUp.set(foot.clipUp);
                        foot.holdBack.set(foot.clipBack);
                    }

                    foot.grip = 1.0f;
                    foot.hasRest = true;
                } else {
                    foot.restModel.lerp(scratch2.set(restX, 0.0f, restZ), ease);
                    foot.poleModel.lerp(scratch, ease);
                    // Down at once, up only slowly: the lowest the tips come, not where they are this frame.
                    foot.low = Math.min(low, foot.low + CLEARANCE_RELEASE * (float) dt);

                    // The attitude of the end bone (foot, hand) while this limb is the one on the ground in the clip.
                    if (foot.endIndex >= 0 && stance) {
                        foot.holdUp.lerp(foot.clipUp, ease);
                        foot.holdBack.lerp(foot.clipBack, ease);
                    }
                }

                // How far off the surface the clip holds the tip (the model's Y is "away from the surface") - and, for
                // a limb with an end bone, the correction that puts the hand's or foot's lowest real point on the
                // surface (worked out where the limb is solved, below).
                foot.baseClearance = Math.max(0.0f, Math.min(maxClearance, foot.low * basis.scale));
                foot.pad = Math.max(-foot.baseClearance, Math.min(maxClearance, foot.pad));
                foot.clearance = foot.baseClearance + foot.pad;
                foot.rest = basis.toWorld(foot.restModel.x(), 0.0f, foot.restModel.z());
            } else {
                foot.restModel.set(foot.clipTip);
                foot.clearance = 0.0f;
                foot.rest = basis.toWorld(foot.clipTip);
            }

            foot.root = basis.toWorld(foot.rootModel);
            foot.freeTip = basis.toWorld(foot.clipTip);

            if (foot.probeTick != gameTime || reset) {
                foot.probeTick = gameTime;
                findHome(entity, basis, foot);
            }
        }

        // Dec 2 - in step with the clip: a foot put down when the clip puts it down stays down for the clip's stance,
        // so it lands half of the ground the body covers in that time ahead of its spot, and is that far behind it when
        // the clip lifts it again.
        if (clipTimed && moving) {
            for (var i = 0; i < legs.length; i++) {
                var foot = state.feet[i];

                if (followsClip(foot) && foot.clipStanceTicks > 0.0f) {
                    foot.ahead = (float) Math.min(maxTrigger * 1.5, speed * foot.clipStanceTicks * 0.5);
                }
            }
        }

        // 2. Who steps. A set may only lift while no leg of the other set is in the air - unless a foot's hold has
        // gone out of reach, or it has been left far behind.
        var stepping = new int[2];

        for (var i = 0; i < legs.length; i++) {
            if (state.feet[i].progress >= 0.0f) {
                stepping[legs[i].group]++;
            }
        }

        for (var i = 0; i < legs.length; i++) {
            var foot = state.feet[i];

            if (foot.rest == null || foot.root == null || foot.freeTip == null) {
                continue;
            }

            var group = legs[i].group;

            if (reset || !foot.placed) {
                // Straight on to its own spot - or, with no hold in reach there, hanging as the clip has it.
                foot.placed = true;
                foot.progress = -1.0f;
                foot.planted = foot.home;
                foot.plantedBlock = foot.home != null ? foot.homeBlock : null;
                foot.plantedFace = foot.home != null ? foot.homeFace : null;
                foot.justPlanted = true;
                continue;
            }

            if (foot.progress >= 0.0f) {
                foot.progress += (float) (dt / foot.stepTicks);

                // A landing the body has since turned away from or outrun: once a tick, pick again.
                if (!foot.toFree && foot.checkTick != gameTime && foot.progress < 1.0f) {
                    foot.checkTick = gameTime;
                    var remaining = (1.0f - foot.progress) * foot.stepTicks;

                    if (
                        !inReach(foot, foot.to, foot.root.add(velocity.scale(remaining)), up, 1.0)
                            && !chooseLanding(entity, basis, foot, velocity, direction, moving, remaining)
                    ) {
                        foot.toFree = true;
                    }
                }

                if (foot.progress >= 1.0f) {
                    foot.planted = foot.toFree ? null : foot.to;
                    foot.plantedBlock = foot.toFree ? null : foot.toBlock;
                    foot.plantedFace = foot.toFree ? null : foot.toFace;
                    foot.progress = -1.0f;
                    foot.justPlanted = true;
                    stepping[group]--;
                }

                continue;
            }

            if (foot.planted == null) {
                // Hanging free: the moment there is a hold in reach, step on to it.
                if (foot.checkTick != gameTime) {
                    foot.checkTick = gameTime;

                    if (chooseLanding(entity, basis, foot, velocity, direction, moving, foot.wholeStep)) {
                        foot.from = foot.freeTip;
                        foot.toFree = false;
                        foot.eased = easing(foot);
                        foot.stepTicks = foot.wholeStep;
                        foot.progress = 0.0f;
                        stepping[group]++;
                    }
                }

                continue;
            }

            var spot = foot.home != null ? foot.home : foot.rest;
            var offset = spot.subtract(foot.planted);
            var distance = offset.length();
            // How far the foot has been left behind its spot, along the way the body is going (0 standing still).
            var behind = offset.dot(direction);
            // Nov 20 - the hold has gone out of the limb's reach (the body rose, dropped or ran on): let go NOW.
            var stretched = !inReach(foot, foot.planted, foot.root, up, 1.0);
            boolean due;
            boolean urgent;

            if (foot.ownReach) {
                // Nov 21 - a limb with its own reach lands further ahead of its spot than it is ever left behind it,
                // so plain distance would send it off again the moment it landed. It is due when it is its own
                // distance BEHIND, as far to the SIDE as any limb may be (the body has turned or slid), or further
                // AHEAD than a full stride can have put it (the body has reversed; judged at full stride, so a limb
                // that has just reached out is not called back as the body slows). Standing still there is no "way
                // the body is going": all of the distance counts as to the side, which is the plain test again.
                var side = offset.subtract(direction.scale(behind)).length();
                due = behind > foot.trigger || side > trigger || -behind > legs[i].reachAhead + legs[i].reachBehind;
                urgent = stretched || distance > Math.max(foot.trigger, foot.ahead) * URGENT;
            } else {
                due = distance > foot.trigger;
                urgent = stretched || distance > foot.trigger * URGENT;
            }

            // Dec 2 - in step with the clip: while it is walking this limb, the limb lifts when the clip lifts it (once
            // a swing) and takes as long to come down as the clip does, so the feet keep the clip's rhythm - the body's
            // bob, the hips, the arms - instead of stepping whenever they happen to fall behind. [tester] "xeno legs
            // also seem a little awkward with the planted feet setting like if they were learning to balance on their
            // legs." Left too far behind or out of reach it still steps at once (urgent, below).
            var rhythm = clipTimed && moving && followsClip(foot);

            if (rhythm) {
                due = !foot.clipStance && !foot.swingUsed && behind > -foot.ahead * 0.5;
            }

            // Standing still a while: tidy up any foot left out of place, one set at a time - once each time it comes
            // to a stop, so an idle clip's sway does not keep it shuffling (Dec 2).
            if (moving) {
                foot.settled = false;
            }

            var settle = state.stillTicks > 8.0 && !foot.settled && distance > trigger * SETTLE_SHARE;
            var early = false;
            // Dec 4 - as long as the clip's own swing, however slowly the clip is being played (it was held to twice
            // the
            // longest plain step, 12 to 14 ticks). A mob may now slow its walk clip to the ground it is really covering
            // (avp_alien XenomorphPlantedLimbs.pace: down to 0.4, a 37-tick swing); a foot that still came down in 14
            // ticks then stood waiting for the clip, landed short and was left trailing far behind the body.
            var time = rhythm && foot.clipSwingTicks > 0.0f ? Math.max(minStepTicks, foot.clipSwingTicks) : foot.wholeStep;

            if (moving && !rhythm) {
                // How far the other set's planted feet have been left behind already - as a share of what each may
                // be - and the least room any of them has left before it must lift.
                var otherShare = Double.NaN;
                var otherRoom = Double.NaN;

                for (var j = 0; j < legs.length; j++) {
                    var other = state.feet[j];

                    if (legs[j].group == group || other.planted == null || other.progress >= 0.0f || other.rest == null) {
                        continue;
                    }

                    var otherSpot = other.home != null ? other.home : other.rest;
                    var left = otherSpot.subtract(other.planted).dot(direction);
                    otherShare = Double.isNaN(otherShare) ? left / other.trigger : Math.max(otherShare, left / other.trigger);
                    otherRoom = Double.isNaN(otherRoom) ? other.trigger - left : Math.min(otherRoom, other.trigger - left);
                }

                if (!Double.isNaN(otherShare)) {
                    var share = behind / foot.trigger;
                    // Both sets falling behind together (a standing start): the one further back goes early, so they
                    // take turns from then on instead of both waiting to the last moment and hopping.
                    early = stepping[1 - group] == 0
                        && share > 0.4
                        && otherShare > 0.2
                        && (share > otherShare || (share == otherShare && group == 0));
                    // ... and no step outlasts the room the other set has left before it must lift too.
                    time = (float) Math.max(minStepTicks, Math.min(time, 0.9 * Math.max(0.0, otherRoom) / speed));
                }
            }

            if ((due || settle || stretched || early) && (urgent || stepping[1 - group] == 0)) {
                if (rhythm) {
                    foot.swingUsed = true;
                }

                if (settle) {
                    foot.settled = true;
                }

                foot.from = foot.planted.add(up.scale(foot.clearance));
                foot.toFree = !chooseLanding(entity, basis, foot, velocity, direction, moving, time);
                foot.checkTick = gameTime;
                foot.eased = easing(foot);
                foot.stepTicks = time;
                foot.progress = 0.0f;
                stepping[group]++;
            }
        }

        // 3. Solve each limb onto its foot and write it.
        for (var i = 0; i < legs.length; i++) {
            var chain = state.chains[i];
            var foot = state.feet[i];

            if (chain == null || foot.rest == null || foot.freeTip == null || !foot.placed) {
                continue;
            }

            Vec3 world;
            var free = false;

            if (foot.progress >= 0.0f) {
                var t = Math.min(foot.progress, 1.0f);
                var lift = stepHeight * 4.0f * t * (1.0f - t);
                // Nov 13 - held off the surface as far as the clip holds it (0 unless the rest spots come from the
                // clip).
                var goal = foot.toFree ? foot.freeTip : foot.to.add(up.scale(foot.clearance));
                // Nov 21 - eased if asked: away from the old hold gathering speed, on to the new one losing it. (The
                // lift stays on plain time, so the limb comes off the surface at once and travels after.)
                var along = t + (t * t * (3.0f - 2.0f * t) - t) * foot.eased;
                world = foot.from.lerp(goal, along).add(up.scale(lift));
                free = foot.toFree;
            } else if (foot.planted == null) {
                // Nov 20 - no hold in reach: the tip goes where the clip has it.
                world = foot.freeTip;
                free = true;
            } else {
                world = foot.planted.add(up.scale(foot.clearance));
            }

            basis.toModel(world, target);

            if (restFromClip) {
                var limb = Objects.requireNonNull(foot.limb);
                limb.solve(chain, target, foot.poleModel);

                if (foot.endIndex >= 0) {
                    // Held to the surface's attitude while it has (or is stepping to) a hold; the clip's otherwise.
                    var want = free ? 0.0f : 1.0f;
                    foot.grip += Math.max(-(float) dt * 0.5f, Math.min((float) dt * 0.5f, want - foot.grip));
                    scratch.set(foot.clipUp).lerp(foot.holdUp, foot.grip);
                    scratch2.set(foot.clipBack).lerp(foot.holdBack, foot.grip);
                    limb.orient(chain, foot.endIndex, scratch, scratch2);

                    if (foot.end != null) {
                        foot.end.write(foot.grip);

                        // Nov 20 - ON the surface, not in it. While the limb is planted: how far the lowest real
                        // corner of its last bone, its hand or foot and its claws is below the face it holds (or above
                        // it), and the limb is solved again that much higher (or lower). One correction a frame; a
                        // planted limb is there for many frames, and after the first it is within a fiftieth of a
                        // block - after three, exact (run on the drone's model: see the ledger).
                        if (foot.progress < 0.0f && foot.planted != null) {
                            var surface = target.y() - foot.clearance / basis.scale;
                            foot.end.lowest(chain, legs[i].bones.length - 1, MODEL_UP);
                            // How far too deep it is: the claws past their bite, or anything else past its press -
                            // whichever is worse. (Negative: it can come down that far.)
                            var sunk = (surface - foot.end.lowestOfRest()) * basis.scale - clawBite * REST_BITE_SHARE;

                            if (foot.end.lowestOfTips() != Float.MAX_VALUE) {
                                sunk = Math.max(sunk, (surface - foot.end.lowestOfTips()) * basis.scale - clawBite);
                            }

                            var pad = Math.max(-foot.baseClearance, Math.min(maxClearance, foot.pad + sunk));

                            if (Math.abs(sunk) > CONTACT_SLACK && pad != foot.pad) {
                                foot.pad = pad;
                                foot.clearance = foot.baseClearance + pad;

                                // Again from the clip's pose, exactly as the first time.
                                for (var j = 0; j < chain.size(); j++) {
                                    var clip = chain.bone(j).animatedRotation();
                                    chain.setRotation(j, clip.x(), clip.y(), clip.z());
                                }

                                limb.prepare(chain);
                                basis.toModel(foot.planted.add(up.scale(foot.clearance)), target);
                                limb.solve(chain, target, foot.poleModel);
                                limb.orient(chain, foot.endIndex, scratch, scratch2);
                            }
                        }
                    }
                }
            } else {
                solver.solve(chain, legs[i].effector, target, List.of());
            }

            chain.apply();

            if (SurfaceClimbDebug.isEnabled()) {
                debugLimb(entity, i, chain, basis, foot, gameTime);
            }
        }
    }

    // ---------------------------------------------------------------- footholds

    /**
     * Dec 2 - how long the clip keeps this limb on the ground and how long it swings it, measured from the clip itself
     * (a running average of the last few strides), and whether it is on the ground in the clip now.
     */
    private static void trackClipRhythm(Foot foot, boolean stance, double dt, boolean reset) {
        if (reset) {
            foot.clipStance = stance;
            foot.clipAge = 0.0f;
            foot.swingUsed = !stance;
            return;
        }

        if (stance != foot.clipStance) {
            var age = foot.clipAge;

            if (age >= CLIP_PHASE_MIN && age <= CLIP_PHASE_MAX) {
                if (foot.clipStance) {
                    foot.clipStanceTicks = foot.clipStanceTicks > 0.0f ? foot.clipStanceTicks + (age - foot.clipStanceTicks) * 0.5f : age;
                } else {
                    foot.clipSwingTicks = foot.clipSwingTicks > 0.0f ? foot.clipSwingTicks + (age - foot.clipSwingTicks) * 0.5f : age;
                }
            }

            foot.clipAge = 0.0f;
            foot.clipStance = stance;

            if (stance) {
                // Down again in the clip: the next swing may lift it.
                foot.swingUsed = false;
                foot.sinceSwing = 0.0f;
            }
        }

        foot.clipAge += (float) dt;

        if (stance) {
            foot.sinceSwing += (float) dt;
        }
    }

    /** {@return whether the clip is walking this limb now: it has swung it within the last little while} */
    private static boolean followsClip(Foot foot) {
        return foot.clipSwingTicks > 0.0f && (!foot.clipStance || foot.sinceSwing < CLIP_RHYTHM_TICKS);
    }

    /**
     * Nov 20 - which limb is which limb's mirror twin (left foot and right foot, left hand and right hand): the limb of
     * the OTHER stepping set, with as many bones, whose bind-pose tip is this one's mirror image. Worked out once.
     */
    private void pairTwins(AzPoseContext<T> pose, State state) {
        for (var i = 0; i < legs.length; i++) {
            var chain = state.chain(pose, i, legs[i], true);
            var foot = state.feet[i];
            foot.twin = -1;

            if (chain == null || foot.limb == null) {
                continue;
            }

            for (var j = 0; j < chain.size(); j++) {
                var bind = chain.bone(j).bindRotation();
                chain.setRotation(j, bind.x(), bind.y(), bind.z());
            }

            foot.limb.tip(chain, foot.clipTip);
        }

        for (var i = 0; i < legs.length; i++) {
            if (state.chains[i] == null) {
                continue;
            }

            var tip = state.feet[i].clipTip;
            var best = TWIN_DISTANCE;

            for (var j = 0; j < legs.length; j++) {
                if (j == i || state.chains[j] == null || legs[j].group == legs[i].group || legs[j].bones.length != legs[i].bones.length) {
                    continue;
                }

                var other = state.feet[j].clipTip;
                var distance = scratch.set(-other.x(), other.y(), other.z()).distance(tip);

                if (distance < best) {
                    best = distance;
                    state.feet[i].twin = j;
                }
            }
        }
    }

    /** {@return the length of a chain posed as it is: root to tip along its joints, model blocks} */
    private float chainLength(AzBoneChain chain, Vector3f tip) {
        var length = 0.0f;
        chain.joint(0, scratch);

        for (var j = 1; j < chain.size(); j++) {
            chain.joint(j, scratch2);
            length += scratch.distance(scratch2);
            scratch.set(scratch2);
        }

        return length + scratch.distance(tip);
    }

    /**
     * {@return whether the limb can hold a point on a surface} The tip rides {@code foot.clearance} off the surface;
     * the limb reaches {@code foot.reach} from its root without straightening; {@code share} is how much of that reach
     * is allowed.
     */
    private static boolean inReach(Foot foot, Vec3 surface, Vec3 root, Vec3 up, double share) {
        var dx = surface.x + up.x * foot.clearance - root.x;
        var dy = surface.y + up.y * foot.clearance - root.y;
        var dz = surface.z + up.z * foot.clearance - root.z;
        var reach = foot.reach * share;
        return dx * dx + dy * dy + dz * dz <= reach * reach;
    }

    /**
     * How far the step this limb is starting is eased (0 a steady speed, 1 fully): not at all unless the builder asked;
     * and for a limb with its own reach, only as far as that reach is in use - a hand sliding sideways crosses under
     * its own shoulder, where easing would carry it closer still (run on the drone: see the ledger, section 24).
     */
    private float easing(Foot foot) {
        if (!smoothSteps) {
            return 0.0f;
        }

        return foot.ownReach ? foot.reachShare : 1.0f;
    }

    /** A point at this share of the way from the body's centre line out to the limb's rest spot (1 = the spot). */
    private Vec3 inward(Basis basis, Foot foot, float share) {
        return restFromClip
            ? basis.toWorld(foot.restModel.x() * share, 0.0f, foot.restModel.z())
            : basis.toWorld(foot.restModel.x() * share, foot.restModel.y(), foot.restModel.z());
    }

    /**
     * Nov 20 - a limb's HOME: the surface under its rest spot, if the limb can reach it. If not - the spot is over the
     * edge of a ledge, or over a gap - the surface under a point halfway in toward the body's centre line, then on the
     * centre line itself: a foot finds the edge it is standing by instead of hanging beside it. Null when there is no
     * hold in reach at all. Up to three surface searches, once a tick. The choice made last tick is kept out to the
     * limb's whole reach and a different one is taken only a little inside it, so a hold right at the limit (a drop of
     * a few snow layers, under a body that bobs) does not flick between two answers.
     */
    private void findHome(LivingEntity entity, Basis basis, Foot foot) {
        var rest = Objects.requireNonNull(foot.rest);
        var root = Objects.requireNonNull(foot.root);

        for (var attempt = 0; attempt < 3; attempt++) {
            var ground = probe(entity, attempt == 0 ? rest : inward(basis, foot, attempt == 1 ? 0.5f : 0.0f), basis.y);

            if (ground != null && inReach(foot, ground, root, basis.y, attempt == foot.homeChoice ? 1.0 : 0.96)) {
                foot.home = ground;
                foot.homeBlock = probeBlock;
                foot.homeFace = probeFace;
                foot.homeChoice = attempt;
                return;
            }
        }

        foot.home = null;
        foot.homeBlock = null;
        foot.homeFace = null;
        foot.homeChoice = -1;
    }

    /**
     * Nov 20 - WHERE A STEP LANDS. Not where the rest spot is now: where it WILL be when the foot comes down
     * ({@code remaining} ticks on, at the body's present speed), plus the lead - and only where the limb will reach
     * from where its root will be by then. Tried in turn, the first that holds wins:
     * <ol>
     * <li>the full lead - made longer by whatever the limb's reach cuts off the far end of the stride (a body carried
     * high, as at a run, cannot leave a foot far behind, so it must put it further ahead);</li>
     * <li>that point pulled in to the edge of the limb's reach;</li>
     * <li>half the lead; no lead;</li>
     * <li>in toward the body's centre line (a ledge's edge).</li>
     * </ol>
     * Standing still there is no lead and the answer is the limb's home.
     *
     * @return whether a landing was found; it is in {@code foot.to}, {@code foot.toBlock} and {@code foot.toFace}
     */
    private boolean chooseLanding(
        LivingEntity entity,
        Basis basis,
        Foot foot,
        Vec3 velocity,
        Vec3 direction,
        boolean moving,
        float remaining
    ) {
        var up = basis.y;
        var trigger = foot.trigger;
        var ahead = foot.ahead;
        var rest = Objects.requireNonNull(foot.rest);
        var root = Objects.requireNonNull(foot.root);

        if (!moving) {
            if (foot.home == null) {
                return false;
            }

            foot.to = foot.home;
            foot.toBlock = foot.homeBlock;
            foot.toFace = foot.homeFace;
            return true;
        }

        var shift = velocity.scale(remaining);
        var rootThen = root.add(shift);
        var spot = foot.home != null ? foot.home : rest;
        // How far behind its spot the limb's reach lets the foot be left, from the height the root rides at now.
        var height = root.subtract(spot).dot(up) - foot.clearance;
        var hold = Math.sqrt(Math.max(0.0, foot.reach * foot.reach - height * height));
        var room = hold - root.subtract(spot).dot(direction);
        var base = rest.add(shift);
        var desired = base.add(direction.scale(ahead + Math.max(0.0, trigger - room)));
        Vec3 pulled = null;

        for (var attempt = 0; attempt < 6; attempt++) {
            Vec3 point;

            switch (attempt) {
                case 0 -> point = desired;
                case 1 -> point = pulled;
                case 2 -> point = desired.add(base).scale(0.5);
                case 3 -> point = base;
                case 4 -> point = inward(basis, foot, 0.5f).add(shift);
                default -> point = inward(basis, foot, 0.0f).add(shift);
            }

            if (point == null) {
                continue;
            }

            var ground = probe(entity, point, up);

            if (ground == null) {
                continue;
            }

            if (inReach(foot, ground, rootThen, up, LAND_REACH)) {
                foot.to = ground;
                foot.toBlock = probeBlock;
                foot.toFace = probeFace;
                return true;
            }

            if (attempt == 0) {
                // Too far: slide it along the surface toward the point under the root, to the edge of the reach.
                var tip = ground.add(up.scale(foot.clearance));
                var above = rootThen.subtract(tip).dot(up);
                var radius = Math.sqrt(Math.max(0.0, foot.reach * LAND_REACH * foot.reach * LAND_REACH - above * above));
                var out = tip.subtract(rootThen.subtract(up.scale(above)));
                var outLength = out.length();

                if (outLength > 1.0E-4 && radius > 0.0) {
                    pulled = desired.subtract(out.scale(1.0 - 0.97 * radius / outLength));
                }
            }
        }

        return false;
    }

    // ---------------------------------------------------------------- diagnostics

    /** How often (in ticks) a limb that stays planted is logged again; a limb is always logged when it lands. */
    private static final long DEBUG_LOG_EVERY_TICKS = 40L;

    /** The most limb lines written to the log in any one second, over every mob: a swarm must not flood it. */
    private static final int DEBUG_MAX_LINES_PER_SECOND = 30;

    private static long debugSecond;

    private static int debugLinesThisSecond;

    /**
     * 🚨 Nov 13 - WHERE A LIMB IS PLANTED, AGAINST THE BLOCK IT IS ON. [stated] "add into the diag command we made for
     * the pathfinding check to see where the planted point is in relation to the block its against".
     * <p>
     * Runs only while {@code /blib debug climbing on} is in effect. That switch lives on the server
     * (SurfaceClimbDebug); this code is the client's, and reads the same switch - so it shows in a single-player or
     * LAN-host game, where both are one program, and not for a player on a dedicated server.
     * </p>
     * <p>
     * <b>In the world</b>, once a tick per planted limb: a GREEN sparkle at the spot on the block the limb is planted
     * on, and a small FLAME at the limb's tip as it was actually solved. On a good plant the flame sits just off the
     * sparkle. A flame hanging in the air away from its sparkle is a limb that could not reach; a flame with no sparkle
     * is a limb that found no surface in its reach and hangs as the clip has it (Nov 20).
     * </p>
     * <p>
     * <b>In latest.log</b>, tagged {@code [ClimbDebug] limb}, when a limb lands and every two seconds while it stays:
     * which mob and limb, the block and face it is on, the planted point, how far the tip is OFF the face (negative:
     * sunk into it) beside how far it was asked to be, how far to the SIDE of the planted point it ended up, and how
     * far the planted point is from the middle of that block's face.
     * </p>
     */
    private void debugLimb(LivingEntity entity, int index, AzBoneChain chain, Basis basis, Foot foot, long gameTime) {
        if (foot.progress >= 0.0f || foot.freeTip == null) {
            return;
        }

        // The tip as solved, back in the world.
        chain.pointOnBone(
            legs[index].bones.length - 1,
            legs[index].effector.x(),
            legs[index].effector.y(),
            legs[index].effector.z(),
            scratch
        );
        var tip = basis.toWorld(scratch);
        var surface = foot.planted != null ? foot.planted : foot.freeTip;
        var offset = tip.subtract(surface);
        var off = offset.dot(basis.y);
        var side = offset.subtract(basis.y.scale(off)).length();

        if (foot.debugParticleTick != gameTime) {
            foot.debugParticleTick = gameTime;
            var level = entity.level();

            if (foot.planted != null && foot.plantedBlock != null) {
                level.addParticle(ParticleTypes.HAPPY_VILLAGER, surface.x, surface.y, surface.z, 0.0, 0.0, 0.0);
            }

            level.addParticle(ParticleTypes.SMALL_FLAME, tip.x, tip.y, tip.z, 0.0, 0.0, 0.0);
        }

        var landed = foot.justPlanted;
        foot.justPlanted = false;

        if (!landed && gameTime - foot.debugLogTick < DEBUG_LOG_EVERY_TICKS) {
            return;
        }

        var second = System.currentTimeMillis() / 1000L;

        if (second != debugSecond) {
            debugSecond = second;
            debugLinesThisSecond = 0;
        }

        if (debugLinesThisSecond >= DEBUG_MAX_LINES_PER_SECOND) {
            return;
        }

        debugLinesThisSecond++;
        foot.debugLogTick = gameTime;

        var who = entity.getType().toShortString() + "#" + entity.getId() + " limb " + index + " ("
            + legs[index].bones[legs[index].bones.length - 1] + ")";

        if (foot.planted == null || foot.plantedBlock == null) {
            BLib.LOGGER.info(
                "[ClimbDebug] limb {} {}: NO SURFACE found under its rest spot within reach - held in the air at ({}, {}, {})",
                who,
                landed ? "landed" : "holding",
                round2(surface.x),
                round2(surface.y),
                round2(surface.z)
            );
            return;
        }

        var block = entity.level().getBlockState(foot.plantedBlock);
        var face = foot.plantedFace;
        // Where on the block's face the point is: its distance from the middle of that face.
        var middle = Vec3.atCenterOf(foot.plantedBlock);

        if (face != null) {
            middle = middle.add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
        }

        BLib.LOGGER.info(
            "[ClimbDebug] limb {} {} on {} at {} {} face, point ({}, {}, {}): tip {} {} the face (asked for {} off), {} to the "
                + "side; point is {} from the middle of that face",
            who,
            landed ? "landed" : "holding",
            block.getBlock().getName().getString(),
            foot.plantedBlock.toShortString(),
            face == null ? "?" : face.getName(),
            round2(surface.x),
            round2(surface.y),
            round2(surface.z),
            round2(Math.abs(off)),
            off >= 0.0 ? "off" : "SUNK INTO",
            round2(foot.clearance),
            round2(side),
            round2(surface.distanceTo(middle))
        );
    }

    private static String round2(double value) {
        return String.format(java.util.Locale.ROOT, "%.2f", value);
    }

    /** {@return the surface under {@code point} along the body's down, or null} */
    private @Nullable Vec3 probe(LivingEntity entity, Vec3 point, Vec3 up) {
        var from = point.add(up.scale(probeUp));
        var to = point.subtract(up.scale(probeDown));
        var hit = entity.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, entity));

        // Nov 13 - a search that STARTS inside a block is answered at once, at its own starting point (the game's
        // ray test does that): that is not a surface, it is the middle of a block the search began in - a step up
        // taller than the search reaches. Counted as nothing found, so the limb is never planted inside a block.
        if (hit.getType() != HitResult.Type.BLOCK || hit.isInside()) {
            probeBlock = null;
            probeFace = null;
            return null;
        }

        // Which block and which of its faces: kept for the diagnostics (debugLimb).
        probeBlock = hit.getBlockPos();
        probeFace = hit.getDirection();

        // Nov 13 - a facade slope: its collision is steps, its drawn face is not. Land on the drawn face.
        var onSlope = facadeSlopeSurface(entity, hit.getBlockPos(), from, to);

        return onSlope != null ? onSlope : hit.getLocation();
    }

    /**
     * 🚨 Nov 13 - THE DRAWN FACE OF A SLOPE, NOT ITS STEPS. [stated] "you mentioned slabs and stairs but remember we
     * now have unique shapes like slops please account for those blocks too".
     * <p>
     * Every block is found by the same search - a ray against its COLLISION - so a facade slope, corner or triangle is
     * found like any slab or stair. But Minecraft collision is boxes only: a facade slope's is a staircase of two-pixel
     * steps (one-pixel for a half slope), each step as high as the HIGHEST point of the real face over it
     * (FacadeGeometry.buildCollision), so the collision sits on or up to two pixels above the face that is drawn. A
     * foot planted on the steps would hover that far off the slope, by a different amount at every step.
     * </p>
     * <p>
     * So where the search lands on a facade block, the same ray is run against that block's real sloped faces - the
     * very polygons its model is built from (FacadeGeometry.faces) - and the foot is planted where it meets one. Flat
     * faces need nothing: there the collision IS the face. If the ray meets no sloped face (it came down on a flat
     * part, or just past an edge) the collision's own answer stands.
     * </p>
     *
     * @return the point on the block's drawn sloped face, or null to keep the collision's answer
     */
    private @Nullable Vec3 facadeSlopeSurface(LivingEntity entity, BlockPos pos, Vec3 from, Vec3 to) {
        var state = entity.level().getBlockState(pos);

        if (
            !(state.getBlock() instanceof FacadeBlock facade)
                || !state.hasProperty(FacadeBlock.FACING)
                || !state.hasProperty(FacadeBlock.HALF)
        ) {
            return null;
        }

        var faces = FacadeGeometry.faces(
            facade.geometryShape(state),
            state.getValue(FacadeBlock.FACING),
            state.getValue(FacadeBlock.HALF)
        );
        // The ray, in the block's own 0..1 space.
        var ox = from.x - pos.getX();
        var oy = from.y - pos.getY();
        var oz = from.z - pos.getZ();
        var dx = to.x - from.x;
        var dy = to.y - from.y;
        var dz = to.z - from.z;
        var best = Double.MAX_VALUE;
        Direction bestSide = null;

        for (var face : faces) {
            if (!face.sloped()) {
                continue;
            }

            var normal = face.normal();
            var xyz = face.xyz();
            var facing = normal[0] * dx + normal[1] * dy + normal[2] * dz;

            // Only a face the ray is coming at from outside.
            if (facing > -1.0E-6) {
                continue;
            }

            var along = (normal[0] * (xyz[0] - ox) + normal[1] * (xyz[1] - oy) + normal[2] * (xyz[2] - oz)) / facing;

            if (along < 0.0 || along > 1.0 || along >= best) {
                continue;
            }

            var px = ox + dx * along;
            var py = oy + dy * along;
            var pz = oz + dz * along;
            var inside = true;

            // Inside the face: on the inner side of each of its edges (wound counter-clockwise seen from outside; a
            // triangle repeats one of its corners, which makes an edge of no length - skipped).
            for (var corner = 0; corner < 4 && inside; corner++) {
                var a = corner * 3;
                var b = ((corner + 1) % 4) * 3;
                var ex = xyz[b] - xyz[a];
                var ey = xyz[b + 1] - xyz[a + 1];
                var ez = xyz[b + 2] - xyz[a + 2];

                if (ex * ex + ey * ey + ez * ez < 1.0E-10) {
                    continue;
                }

                var qx = px - xyz[a];
                var qy = py - xyz[a + 1];
                var qz = pz - xyz[a + 2];
                var side = (ey * qz - ez * qy) * normal[0] + (ez * qx - ex * qz) * normal[1] + (ex * qy - ey * qx) * normal[2];

                if (side < -1.0E-4) {
                    inside = false;
                }
            }

            if (inside) {
                best = along;
                bestSide = face.shade();
            }
        }

        if (bestSide == null) {
            return null;
        }

        probeFace = bestSide;

        return new Vec3(from.x + dx * best, from.y + dy * best, from.z + dz * best);
    }

    /** The block and face the last {@link #probe} hit; read straight after it. */
    private @Nullable BlockPos probeBlock;

    private @Nullable Direction probeFace;

    /**
     * One leg: its bone chain from hip to foot, where on the last bone the foot is, which set it steps with, the bone
     * after the last (a foot, a hand) whose attitude is held, if any, and its own stride (how far ahead of its rest
     * spot it lands and how far behind it lets go, blocks) - both 0 for a leg that uses the set's.
     */
    private record Leg(
        String[] bones,
        AzIkEffector effector,
        int group,
        @Nullable String endBone,
        float reachAhead,
        float reachBehind
    ) {}

    /** The renderer's model-to-world placement for this frame: upright and turned, or flat on a climbing surface. */
    private record Basis(
        Vec3 origin,
        Vec3 x,
        Vec3 y,
        Vec3 z,
        float scale
    ) {

        static Basis of(LivingEntity entity, float partialTick) {
            var scale = entity.getScale() <= 0.0f ? 1.0f : entity.getScale();
            var climb = SurfaceClimbPose.of(entity, partialTick);
            var origin = entity.getPosition(partialTick);

            if (climb != null) {
                return new Basis(origin.add(climb.offset()), climb.modelX(), climb.modelY(), climb.modelZ(), scale);
            }

            // Same turn as AzEntityModelSpace: 180 - body yaw.
            var yaw = Math.toRadians(AzEntityModelSpace.renderYaw(entity, partialTick));
            return new Basis(
                origin,
                new Vec3(-Math.cos(yaw), 0.0, -Math.sin(yaw)),
                new Vec3(0.0, 1.0, 0.0),
                new Vec3(Math.sin(yaw), 0.0, -Math.cos(yaw)),
                scale
            );
        }

        Vec3 toWorld(Vector3f model) {
            return toWorld(model.x, model.y, model.z);
        }

        Vec3 toWorld(float modelX, float modelY, float modelZ) {
            return origin
                .add(x.scale(modelX * scale))
                .add(y.scale(modelY * scale))
                .add(z.scale(modelZ * scale));
        }

        Vector3f toModel(Vec3 world, Vector3f dest) {
            var d = world.subtract(origin).scale(1.0 / scale);
            return dest.set((float) d.dot(x), (float) d.dot(y), (float) d.dot(z));
        }
    }

    private static final class Foot {

        /**
         * This frame, model space: the limb's tip, first bending joint and root as the clip (or bind pose) has them.
         */
        final Vector3f clipTip = new Vector3f();

        final Vector3f clipMid = new Vector3f();

        final Vector3f rootModel = new Vector3f();

        /** This frame, model space: the end bone's own Y and Z axes as the clip has them. */
        final Vector3f clipUp = new Vector3f(0.0f, 1.0f, 0.0f);

        final Vector3f clipBack = new Vector3f(0.0f, 0.0f, 1.0f);

        boolean sampled;

        /** The limb's rest spot in model space (rest-from-clip: the middle of the mirror pair, eased). */
        final Vector3f restModel = new Vector3f();

        /** Where the first bending joint (knee, elbow) is kept toward: the pair's middle, eased; model space. */
        final Vector3f poleModel = new Vector3f();

        /** The end bone's attitude while its limb is the one on the ground in the clip, eased; model space. */
        final Vector3f holdUp = new Vector3f(0.0f, 1.0f, 0.0f);

        final Vector3f holdBack = new Vector3f(0.0f, 0.0f, 1.0f);

        boolean hasRest;

        /** The lowest the pair's tips come, model blocks: rises only slowly. */
        float low;

        /** How far off the surface the tip rides, in blocks. */
        float clearance;

        /** 1 while the end bone is held to its on-the-ground attitude, 0 while it follows the clip. */
        float grip = 1.0f;

        /** The mirror twin's index, or -1. */
        int twin = -1;

        /** The end bone's index in the chain, or -1. */
        int endIndex = -1;

        /** The end bone's fingers, toes and claws, and the measure of how low they reach; null without an end bone. */
        @Nullable
        AzLimbEnd end;

        /** How far off the surface the clip holds the tip, blocks - before {@link #pad}. */
        float baseClearance;

        /** What is added to that so the end's lowest real point sits on the surface, blocks. */
        float pad;

        @Nullable
        AzLimbIk limb;

        /** The furthest the tip can be held from the root, world blocks. */
        float reach;

        /** This frame: whether the limb has its own stride ({@link Builder#reach}) rather than the set's. */
        boolean ownReach;

        /** This frame: how much of its own stride is in use, 0 to 1 (all of it going head-first; 0 without one). */
        float reachShare;

        /** How far the step in progress is eased, 0 to 1: fixed when the step starts. */
        float eased;

        /** This frame: how far behind its spot the limb is left before it steps, blocks. */
        float trigger = 0.25f;

        /** This frame: how far ahead of its spot a step lands, blocks. */
        float ahead;

        /** This frame: how long an unhurried step takes, ticks. */
        float wholeStep = 3.0f;

        /** This frame, in the world: the rest spot, the limb's root, and the tip as the clip has it. */
        @Nullable
        Vec3 rest;

        @Nullable
        Vec3 root;

        @Nullable
        Vec3 freeTip;

        /** The hold the limb would stand on now (see findHome), or null: found once a tick. */
        @Nullable
        Vec3 home;

        @Nullable
        BlockPos homeBlock;

        @Nullable
        Direction homeFace;

        /** Which of findHome's three places the home was found at last tick (0 = under the rest spot), or -1. */
        int homeChoice = -1;

        long probeTick = Long.MIN_VALUE;

        boolean placed;

        /** The point on the surface the limb is planted on; null while it hangs free. */
        @Nullable
        Vec3 planted;

        /** Nov 13 - for the diagnostics: the block and face each surface point is on, and what has been shown. */
        @Nullable
        BlockPos plantedBlock;

        @Nullable
        Direction plantedFace;

        /**
         * A step: from where the tip was, to a point on a surface - or, {@code toFree}, to wherever the clip has it.
         */
        Vec3 from = Vec3.ZERO;

        Vec3 to = Vec3.ZERO;

        @Nullable
        BlockPos toBlock;

        @Nullable
        Direction toFace;

        boolean toFree;

        float progress = -1.0f;

        float stepTicks = 3.0f;

        long checkTick = Long.MIN_VALUE;

        boolean justPlanted;

        long debugParticleTick = Long.MIN_VALUE;

        long debugLogTick = Long.MIN_VALUE;

        /** Dec 2 - whether the clip has this limb on the ground this frame (with {@link Builder#clipTimed}). */
        boolean clipStance = true;

        /** Dec 2 - ticks since the clip last put this limb down or lifted it. */
        float clipAge;

        /** Dec 2 - the clip's own stance and swing, averaged over the last few strides, ticks; 0 until seen. */
        float clipStanceTicks;

        float clipSwingTicks;

        /** Dec 2 - ticks the clip has had this limb down since it last swung it. */
        float sinceSwing = Float.MAX_VALUE;

        /** Dec 2 - this swing of the clip has already lifted the limb. */
        boolean swingUsed;

        /** Dec 2 - standing still, this limb has had its one tidy-up step. */
        boolean settled;
    }

    private static final class State {

        AzBoneChain[] chains = new AzBoneChain[0];

        boolean[] failed = new boolean[0];

        Foot[] feet = new Foot[0];

        boolean paired;

        @Nullable
        Vec3 lastPosition;

        Vec3 velocity = Vec3.ZERO;

        double stillTicks;

        void ensure(int count) {
            if (feet.length == count) {
                return;
            }

            chains = new AzBoneChain[count];
            failed = new boolean[count];
            feet = new Foot[count];
            paired = false;

            for (var i = 0; i < count; i++) {
                feet[i] = new Foot();
            }
        }

        /**
         * The leg's chain, resolved once. With {@code shaped} (rest-from-clip) it carries the leg's end bone after the
         * limb bones if the leg names one and the model has it, and the limb is measured for AzLimbIk.
         */
        @Nullable
        AzBoneChain chain(AzPoseContext<?> pose, int index, Leg leg, boolean shaped) {
            if (chains[index] == null && !failed[index]) {
                var foot = feet[index];
                AzBoneChain chain = null;
                foot.endIndex = -1;

                if (shaped && leg.endBone != null) {
                    var names = Arrays.copyOf(leg.bones, leg.bones.length + 1);
                    names[leg.bones.length] = leg.endBone;
                    chain = AzBoneChain.resolve(pose, names);

                    if (chain != null) {
                        foot.endIndex = leg.bones.length;
                    }
                }

                if (chain == null) {
                    chain = AzBoneChain.resolve(pose, leg.bones);
                }

                if (chain != null && shaped) {
                    foot.limb = AzLimbIk.of(chain, leg.bones.length, leg.effector.x(), leg.effector.y(), leg.effector.z());

                    if (foot.limb == null) {
                        chain = null;
                    } else if (foot.endIndex >= 0) {
                        foot.end = AzLimbEnd.of(pose, chain, foot.endIndex);
                    }
                }

                chains[index] = chain;
                failed[index] = chain == null;
            }

            return chains[index];
        }
    }

    /**
     * Builds an {@link AzPlantedFeet}.
     *
     * @param <T> the animatable type
     */
    public static final class Builder<T extends LivingEntity> {

        private final List<Leg> legs = new ArrayList<>();

        private float triggerDistance = 0.25f;

        private float strideTicks;

        private float maxTrigger;

        private float stepHeight = 0.12f;

        private float minStepTicks = 2.0f;

        private float maxStepTicks = 5.0f;

        private float stepShare = STEP_SHARE;

        private boolean smoothSteps;

        private boolean clipTimed;

        private float probeUp = 0.4f;

        private float probeDown = 0.6f;

        private double maxDistance = 48.0;

        private Predicate<T> active = entity -> true;

        private boolean restFromClip;

        private float restEaseTicks = 8.0f;

        private float maxClearance = 0.5f;

        private float clawBite;

        private Builder() {}

        /**
         * Nov 13 - rest each limb where the playing clip puts its tip, instead of where the bind pose does. For a body
         * whose posture changes what its limbs do - a xenomorph upright, crawling, or on a wall. See the class
         * description. Nov 20: such limbs are solved by {@link AzLimbIk} (the model's own bend, never a straight pole),
         * and a limb whose mirror twin is in the other stepping set rests at the middle of the pair.
         *
         * @param easeTicks    over about how many ticks a change of posture is followed; at least 1
         * @param maxClearance the furthest off the surface a tip is held, in blocks, however high the clip holds it
         * @return this builder
         */
        public Builder<T> restFromClip(float easeTicks, float maxClearance) {
            this.restFromClip = true;
            this.restEaseTicks = Math.max(1.0f, easeTicks);
            this.maxClearance = Math.max(0.0f, maxClearance);
            return this;
        }

        /**
         * Adds a leg.
         *
         * @param group which of the two alternating sets it steps with (0 or 1)
         * @param tipX  the foot's offset from the last bone's pivot, Blockbench pixels
         * @param tipY  the foot's offset from the last bone's pivot, Blockbench pixels
         * @param tipZ  the foot's offset from the last bone's pivot, Blockbench pixels
         * @param bones the leg's bones, hip first, foot bone last
         * @return this builder
         */
        public Builder<T> leg(int group, float tipX, float tipY, float tipZ, String... bones) {
            if (group != 0 && group != 1) {
                throw new IllegalArgumentException("group must be 0 or 1");
            }

            if (bones.length == 0) {
                throw new IllegalArgumentException("a leg needs at least one bone");
            }

            legs.add(new Leg(bones.clone(), new AzIkEffector(tipX, tipY, tipZ), group, null, 0.0f, 0.0f));
            return this;
        }

        /**
         * Nov 20 - names the bone that hangs off the END of the leg just added (the foot on an ankle, the hand on a
         * forearm), so it stops playing the clip while its limb is planted: it is held at the attitude the clip gives
         * it while that limb is the one on the ground, its fingers, toes and claws with it, and the limb is planted so
         * the lowest real point of all of that sits ON the surface ({@link AzLimbEnd}). Used with
         * {@link #restFromClip}; ignored otherwise, and if the model has no such bone under the leg's last bone.
         *
         * @param bone the bone's name; a child (or further descendant) of the leg's last bone
         * @return this builder
         */
        public Builder<T> endBone(String bone) {
            if (legs.isEmpty()) {
                throw new IllegalStateException("add the leg before naming its end bone");
            }

            var leg = legs.remove(legs.size() - 1);
            legs.add(
                new Leg(
                    leg.bones(),
                    leg.effector(),
                    leg.group(),
                    Objects.requireNonNull(bone, "bone"),
                    leg.reachAhead(),
                    leg.reachBehind()
                )
            );
            return this;
        }

        /**
         * Nov 21 - gives the leg just added its OWN stride, in place of the set's {@link #triggerDistance}: [tester] "a
         * pitter patter rather than a actual climbing motion ... their arms reaching up to grasp and pull themselves".
         * The limb comes down {@code ahead} blocks in front of its rest spot - in front being the way the body is going
         * - holds while the body passes, and lets go {@code behind} blocks behind it. So an arm can reach a long way up
         * and let go early, and a leg can keep to what its knee can fold to and its length can stretch to; one distance
         * for both suits neither.
         * <p>
         * Both are the figures at full stride, going head-first. With {@link #stride} they shorten exactly as the
         * trigger distance does when the mob is barely moving (to {@code triggerDistance / maxDistance} of themselves
         * standing), so turning on the spot stays small steps. As the body's travel turns away from head-first they go
         * over to the set's own stride, and sliding sideways or backwards that is all that is used. A landing the limb
         * cannot reach is still pulled in to what it can (AzLimbIk.maxReach), so too large an {@code ahead} costs
         * nothing but the difference.
         * </p>
         * <p>
         * For the two limbs that step together (a hand and the opposite foot) keep {@code ahead + behind} about the
         * same, or one of the pair will step more often than the other.
         * </p>
         *
         * @param ahead  how far in front of its rest spot the limb lands, in blocks; 0 or more
         * @param behind how far behind its rest spot the limb is left before it steps, in blocks; at least 0.02
         * @return this builder
         */
        public Builder<T> reach(float ahead, float behind) {
            if (legs.isEmpty()) {
                throw new IllegalStateException("add the leg before giving it a reach");
            }

            var leg = legs.remove(legs.size() - 1);
            legs.add(
                new Leg(leg.bones(), leg.effector(), leg.group(), leg.endBone(), Math.max(0.0f, ahead), Math.max(0.02f, behind))
            );
            return this;
        }

        /**
         * Nov 21 - how long a step takes, as a share of the time the limb then stays planted (still kept within
         * {@link #stepTicks}). 0.42 unless called. Larger: slower reaches, a little fewer of them, and less time with
         * every limb on the surface. A step is still never allowed to outlast what the other set can hold, so the two
         * sets do not end up in the air together (run on the drone's crawl up to 0.9).
         *
         * @param share the share, 0.2 to 0.9
         * @return this builder
         */
        public Builder<T> stepShare(float share) {
            this.stepShare = Math.max(0.2f, Math.min(0.9f, share));
            return this;
        }

        /**
         * Nov 21 - a stepping limb leaves its hold gathering speed and arrives at the next one losing it, instead of
         * moving at one speed from one to the other and stopping dead: [tester] "pull themselves in fluid motions". The
         * step takes the same time. A limb with its own {@link #reach} is eased as far as that reach is in use (fully
         * going head-first, not at all sliding sideways). Off unless called.
         *
         * @return this builder
         */
        public Builder<T> smoothSteps() {
            this.smoothSteps = true;
            return this;
        }

        /**
         * Dec 2 - steps in time with the playing clip: [tester] "xeno legs also seem a little awkward with the planted
         * feet setting like if they were learning to balance on their legs". While the clip walks a limb (lifts it off
         * the ground and puts it down again), the planted limb lifts when the clip lifts it, once a swing, takes as
         * long as the clip's swing to come down, and lands half the ground the body covers in the clip's stance ahead
         * of its rest spot. The body's bob, the hips and the arms are the clip's, so the feet now land with them
         * instead of whenever each one happens to fall far enough behind. A limb left too far behind or out of reach
         * still steps at once; while the clip stops walking the limb (idle, turning on the spot) it steps by distance
         * as before. Used with {@link #restFromClip}; the limb needs its mirror twin in the other set. Off unless
         * called.
         *
         * @return this builder
         */
        public Builder<T> clipTimed() {
            this.clipTimed = true;
            return this;
        }

        /**
         * Nov 20 - how far the claws of a planted limb sink into the surface it holds, in blocks: [stated] "so the
         * claws dig in a bit but dont completely swallow the hand". For limbs with an {@link #endBone}. The claws are
         * the bones at the very ends (those with no bone below them); the fingers, the hand or foot and the limb stay
         * at the face, pressed in by no more than three tenths of this. 0 (the default): everything rests ON the face.
         *
         * @param blocks the depth
         * @return this builder
         */
        public Builder<T> clawBite(float blocks) {
            this.clawBite = Math.max(0.0f, blocks);
            return this;
        }

        /**
         * How far a foot may fall behind its rest spot before the leg steps, in blocks.
         *
         * @param blocks the distance
         * @return this builder
         */
        public Builder<T> triggerDistance(float blocks) {
            this.triggerDistance = Math.max(0.02f, blocks);
            return this;
        }

        /**
         * Nov 20 - longer strides at speed: the trigger distance grows by the distance the mob covers in {@code ticks},
         * up to {@code maxDistance}. Standing and turning on the spot it steps at {@link #triggerDistance} (short, so
         * its legs do not cross); walking it strides. Off unless called.
         *
         * @param ticks       how many ticks of travel are added to the trigger distance
         * @param maxDistance the longest the trigger distance grows to, in blocks
         * @return this builder
         */
        public Builder<T> stride(float ticks, float maxDistance) {
            this.strideTicks = Math.max(0.0f, ticks);
            this.maxTrigger = Math.max(0.02f, maxDistance);
            return this;
        }

        /**
         * How high a foot lifts mid-step, in blocks.
         *
         * @param blocks the height
         * @return this builder
         */
        public Builder<T> stepHeight(float blocks) {
            this.stepHeight = Math.max(0.0f, blocks);
            return this;
        }

        /**
         * The fastest and slowest a step may take, in ticks; faster movement takes quicker steps.
         *
         * @param min the quickest step
         * @param max the slowest step
         * @return this builder
         */
        public Builder<T> stepTicks(float min, float max) {
            this.minStepTicks = Math.max(1.0f, min);
            this.maxStepTicks = Math.max(this.minStepTicks, max);
            return this;
        }

        /**
         * How far above and below a foot's rest spot the surface is searched for, in blocks.
         *
         * @param up   above
         * @param down below
         * @return this builder
         */
        public Builder<T> probe(float up, float down) {
            this.probeUp = Math.max(0.0f, up);
            this.probeDown = Math.max(0.0f, down);
            return this;
        }

        /**
         * Beyond this distance from the camera the clip's own legs are used and nothing is computed.
         *
         * @param blocks the distance
         * @return this builder
         */
        public Builder<T> maxDistance(double blocks) {
            this.maxDistance = Math.max(1.0, blocks);
            return this;
        }

        /**
         * An extra test, checked every frame, for whether the feet run at all for this mob.
         *
         * @param active the test
         * @return this builder
         */
        public Builder<T> active(Predicate<T> active) {
            this.active = Objects.requireNonNull(active, "active");
            return this;
        }

        /** {@return the modifier} */
        public AzPlantedFeet<T> build() {
            if (legs.isEmpty()) {
                throw new IllegalStateException("planted feet need at least one leg");
            }

            return new AzPlantedFeet<>(this);
        }
    }
}
