package com.blib.api.common.pathfinding.v1.movement;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;

import com.blib.mod.BLib;

/**
 * A mob that fences and fence gates do not stop.
 * <p>
 * Nov 12 - [stated] "Praetorians queens and the larger castes should be able to just go right over the fence shouldnt
 * they? If not then they also should be able to pass through them. NO XENO SHOULD GET STUCK ON A FENCE". A creature
 * four or six blocks tall steps over a railing a block and a half high; the game has no "step over", only "collide", so
 * for a mob that answers true here those two kinds of block simply have no collision - for that mob alone, on the
 * ground, on a wall, in any direction. Its route planner is told the same thing through
 * {@code TerrainEvaluatorConfig.withCanWalkOverFences(true)}, so it plans straight across them.
 * </p>
 * <p>
 * How (read from the game's code, 1.21.1): every entity's collision asks
 * {@code BlockState.getCollisionShape(level, pos, context)}, which calls straight through to the block's own
 * {@code getCollisionShape} with nothing cached in between; for an entity the context is an
 * {@code EntityCollisionContext} that carries it. The two block classes that give these blocks their shape -
 * {@code CrossCollisionBlock} (fences) and {@code FenceGateBlock} - each ask {@link #passes} first (the two
 * {@code Mixin..._ThinBarrierPass} classes). No other block's collision is touched.
 * </p>
 * <p>
 * Glass panes, iron bars and WALLS are NOT included: a window and the bars of a cage still hold it, and the wall block
 * is what the human mod's plastic, concrete and glass "walls" are - a base's wall is not a fence.
 * </p>
 * <p>
 * 🚨 (review pass) THE TWO MIXINS CAN FAIL TO APPLY WITHOUT A WORD. They are {@code require = 0} so that another mod
 * replacing the same method cannot stop the game starting - but then nothing says so, and a mob whose routes are
 * planned straight across fences would walk into one and stand there for good. So nothing may be assumed: an
 * implementation answers true from {@link #blib$passesThinBarriers()} only where {@link #live()} is true, which ASKS a
 * fence and a gate for their shape as a passing mob would and sees whether the answer came back empty. Where it did
 * not, such a mob is treated like any other: it collides, and its routes go over, round or through by digging.
 * </p>
 */
public interface ThinBarrierPasser {

    /** {@return whether fences and fence gates have no collision for this mob right now} */
    boolean blib$passesThinBarriers();

    /**
     * {@return whether the collision being asked about is for a mob that passes thin barriers}
     *
     * @param context the collision context a block was asked for its shape with
     */
    static boolean passes(CollisionContext context) {
        // The check in live() below: it asks with no mob at all, on this thread, and must be told yes.
        var probing = Probe.thread;

        if (probing != null && probing == Thread.currentThread()) {
            return true;
        }

        return context instanceof EntityCollisionContext entityContext
            && entityContext.getEntity() instanceof ThinBarrierPasser passer
            && passer.blib$passesThinBarriers();
    }

    /**
     * {@return whether the pass-through is really in effect in this game}: whether a fence and a fence gate, asked for
     * their collision as a passing mob would ask, answer "none". Worked out once, the first time it is asked (any time
     * after the game's blocks exist), and remembered. Says so in the log, once, if it is not.
     */
    static boolean live() {
        var known = Probe.live;

        if (known != null) {
            return known;
        }

        synchronized (Probe.class) {
            known = Probe.live;

            if (known != null) {
                return known;
            }

            var result = false;
            Probe.thread = Thread.currentThread();

            try {
                // The three-argument form on the state: read from the game's code, it calls the block every time and
                // caches nothing, so asking here leaves nothing behind for a real collision to pick up.
                result = Blocks.OAK_FENCE.defaultBlockState()
                    .getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, CollisionContext.empty())
                    .isEmpty()
                    && Blocks.OAK_FENCE_GATE.defaultBlockState()
                        .getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, CollisionContext.empty())
                        .isEmpty();
            } catch (RuntimeException exception) {
                result = false;
            } finally {
                Probe.thread = null;
            }

            if (!result) {
                BLib.LOGGER.warn(
                    "[BLib] Fence pass-through is NOT active: the fence/fence-gate collision mixins did not apply "
                        + "(another mod may replace that method). Large mobs will treat fences as ordinary obstacles."
                );
            }

            Probe.live = result;

            return result;
        }
    }

    /** What {@link #live()} remembers, and the thread it is asking on while it asks. */
    final class Probe {

        private static volatile Thread thread;

        private static volatile Boolean live;

        private Probe() {}
    }
}
