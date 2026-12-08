package com.blib.api.common.block.v1;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.Nullable;

import com.blib.mod.common.gameplay.block.entity.TickingLightBlockEntity;
import com.blib.mod.common.registry.init.BLibBlocks;

/**
 * A short-lived light at a flash, such as a muzzle flash. Each toggle costs a light update, block update and chunk
 * re-mesh, so a light already burning nearby is extended instead, none is placed where it is already bright, and lights
 * change without neighbour updates.
 */
public class DynamicBlockLighting {

    private static final int DEFAULT_MAX_DISTANCE = 2;

    /** At or above this brightness a flash adds nothing anyone could see. */
    private static final int ALREADY_BRIGHT = 12;

    /** Set and remove without telling the neighbours: only the clients need to know. */
    private static final int FLAGS = Block.UPDATE_CLIENTS;

    public static void emitTemporaryLight(Entity entity) {
        emitTemporaryLight(entity.level(), entity.blockPosition(), DEFAULT_MAX_DISTANCE);
    }

    public static void emitTemporaryLight(Entity entity, int maxDistance) {
        emitTemporaryLight(entity.level(), entity.blockPosition(), maxDistance);
    }

    public static void emitTemporaryLight(Level level, BlockPos blockPos) {
        emitTemporaryLight(level, blockPos, DEFAULT_MAX_DISTANCE);
    }

    public static void emitTemporaryLight(Level level, BlockPos blockPos, int maxDistance) {
        if (level.isClientSide || blockPos == null || !level.isLoaded(blockPos)) {
            return;
        }

        // One still burning nearby: keep it lit. This is the common case - every round after the first.
        var lit = findExisting(level, blockPos, maxDistance);

        if (lit != null) {
            if (level.getBlockEntity(lit) instanceof TickingLightBlockEntity light) {
                light.refresh(0);
            }

            return;
        }

        if (level.getMaxLocalRawBrightness(blockPos) >= ALREADY_BRIGHT) {
            return;
        }

        var free = findAir(level, blockPos, maxDistance);

        if (free != null) {
            level.setBlock(free, BLibBlocks.TICKING_LIGHT.get().defaultBlockState(), FLAGS);
        }
    }

    /** Takes a temporary light away, quietly. Called by the light itself when its time is up. */
    public static void remove(Level level, BlockPos pos) {
        level.setBlock(pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), FLAGS);
    }

    private static @Nullable BlockPos findExisting(Level level, BlockPos centre, int maxDistance) {
        var light = BLibBlocks.TICKING_LIGHT.get();
        var pos = new BlockPos.MutableBlockPos();

        for (var x = -maxDistance; x <= maxDistance; x++) {
            for (var y = -maxDistance; y <= maxDistance; y++) {
                for (var z = -maxDistance; z <= maxDistance; z++) {
                    pos.setWithOffset(centre, x, y, z);

                    if (level.getBlockState(pos).is(light)) {
                        return pos.immutable();
                    }
                }
            }
        }

        return null;
    }

    /** The nearest air: the spot itself first, then outward. */
    private static @Nullable BlockPos findAir(Level level, BlockPos centre, int maxDistance) {
        var offsets = new int[maxDistance * 2 + 1];

        for (var i = 2; i <= maxDistance * 2; i += 2) {
            offsets[i - 1] = i / 2;
            offsets[i] = -i / 2;
        }

        var pos = new BlockPos.MutableBlockPos();

        for (var x : offsets) {
            for (var y : offsets) {
                for (var z : offsets) {
                    pos.setWithOffset(centre, x, y, z);

                    if (level.getBlockState(pos).isAir()) {
                        return pos.immutable();
                    }
                }
            }
        }

        return null;
    }

    private DynamicBlockLighting() {
        throw new UnsupportedOperationException();
    }
}
