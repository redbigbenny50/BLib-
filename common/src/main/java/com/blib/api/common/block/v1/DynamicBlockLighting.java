package com.blib.api.common.block.v1;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.Nullable;

import com.blib.mod.common.gameplay.block.entity.TickingLightBlockEntity;
import com.blib.mod.common.registry.init.BLibBlocks;

/**
 * A short-lived light where something flashes - a muzzle flash, for one.
 * <p>
 * Dec 1 - 🚨 THIS WAS THE GUN STUTTER. [tester] "i keep having these stutters like crazy whenever im shooting a gun".
 * Every shot set a fresh light-15 block at the shooter and the block took itself away five ticks later, and a shot on a
 * spot that was still lit did not keep it lit - so a full-auto gun switched a 15-block light on and off several times a
 * second. Each switch is a full light recalculation on the server, a block update with its neighbour updates, a new
 * block entity, and on every client nearby a re-mesh of the chunk sections around the shooter. Marines did it too.
 * [stated] the guns "should not cause issues at all regardless of the settings". So now:
 * <ul>
 * <li>a light already burning nearby is KEPT LIT for another few ticks instead of a new one being set, so holding the
 * trigger switches the light on once and off once, not once per round;</li>
 * <li>where it is already bright (daylight, a lit room) no light is set at all - it could not be seen;</li>
 * <li>it is set and taken away without neighbour updates (nothing around a muzzle flash needs to hear about it).</li>
 * </ul>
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
