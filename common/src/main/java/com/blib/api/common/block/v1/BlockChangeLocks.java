package com.blib.api.common.block.v1;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiPredicate;

/**
 * Places other mods have locked against change for now (avp_predator locks a fighting arena). Mods that break or place
 * blocks with no player behind them (acid, digging mobs, gunfire, sprayed vapor and fire) ask here first, because those
 * changes never reach a player's break event. Any one lock refusing a spot locks it. With nothing registered every
 * check is a single empty-list test.
 */
public final class BlockChangeLocks {

    private static final List<BiPredicate<Level, BlockPos>> LOCKS = new CopyOnWriteArrayList<>();

    private BlockChangeLocks() {}

    /** Adds a lock; it must be cheap, since it runs for every block a weapon, acid or digging mob touches. */
    public static void register(BiPredicate<Level, BlockPos> lock) {
        LOCKS.add(lock);
    }

    /** Whether the block at {@code pos} must not be broken, replaced or set alight right now. */
    public static boolean isLocked(Level level, BlockPos pos) {
        if (LOCKS.isEmpty()) {
            return false;
        }

        for (var lock : LOCKS) {
            if (lock.test(level, pos)) {
                return true;
            }
        }

        return false;
    }
}
