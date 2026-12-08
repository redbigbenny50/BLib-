package com.blib.api.common.pathfinding.v1.movement;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;

import com.blib.mod.BLib;

/**
 * A mob that fences and fence gates do not stop: they have no collision for it, and its planner should use
 * {@code TerrainEvaluatorConfig.withCanWalkOverFences(true)}. Panes, bars and walls still block it.
 * <p>
 * The two mixins are {@code require = 0} and can fail silently, so answer true from {@code blib$passesThinBarriers()}
 * only where {@link #live()} confirms a fence really has no collision.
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
                // The three-argument form on the state calls the block every time and caches nothing, so asking here
                // leaves nothing
                // behind for a real collision to pick up.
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
