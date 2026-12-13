package com.blib.api.common.block.v1;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public class BlockBreakProgressManager {

    private static final Logger LOGGER = LoggerFactory.getLogger(BlockBreakProgressManager.class);

    // Keyed by dimension and position, so digging in one dimension never shows on the same spot in another.
    private static final Map<Key, Map.Entry<Long, Float>> BLOCK_BREAK_PROGRESS_MAP = new ConcurrentHashMap<>();

    private record Key(
        ResourceKey<Level> dimension,
        long pos
    ) {

        static Key of(Level level, BlockPos pos) {
            return new Key(level.dimension(), pos.asLong());
        }
    }

    public static void tick(Level level) {
        var gameTime = level.getGameTime();

        if (gameTime % (20 * 20) != 0) {
            return;
        }

        // LOGGER.debug(
        // "Cleaning block break progress map ({} entries)",
        // BlockBreakProgressManager.BLOCK_BREAK_PROGRESS_MAP.size()
        // );
        BlockBreakProgressManager.BLOCK_BREAK_PROGRESS_MAP.entrySet().removeIf(entry -> {
            var lastUpdateTimeMillis = entry.getValue().getKey();
            return System.currentTimeMillis() > lastUpdateTimeMillis;
        });
        // LOGGER.debug(
        // "Finished cleaning block break progress map ({} entries)",
        // BlockBreakProgressManager.BLOCK_BREAK_PROGRESS_MAP.size()
        // );
    }

    /**
     * Clears BLib's break progress at {@code pos} and tells nearby clients, but only if BLib was actually tracking
     * progress there. Returns true if it was.
     * <p>
     * {@code MixinServerLevel_BlockBreakProgressManager} calls this on every block change in the world (fluids, leaves,
     * crops, pistons, moving contraptions). {@link #resetProgress} would send a block-destruction packet to every
     * player within 32 blocks each time, so this skips all of that when nothing is tracked, which is almost always.
     */
    public static boolean clearProgressIfTracked(Level level, BlockPos pos) {
        // Runs on every block change, so skip the key allocation when nothing is tracked, which is almost always.
        if (BLOCK_BREAK_PROGRESS_MAP.isEmpty() || BLOCK_BREAK_PROGRESS_MAP.remove(Key.of(level, pos)) == null) {
            return false;
        }

        level.destroyBlockProgress(computeBlockPosHash(pos), pos, -1);
        return true;
    }

    /**
     * Clears the break progress at {@code pos} and always tells nearby clients, tracked or not. For callers that break
     * blocks themselves; the per-block-change hook uses {@link #clearProgressIfTracked}.
     */
    public static void resetProgress(Level level, BlockPos pos) {
        BLOCK_BREAK_PROGRESS_MAP.remove(Key.of(level, pos));
        level.destroyBlockProgress(computeBlockPosHash(pos), pos, -1);
    }

    public static void setProgress(Level level, BlockPos pos, float progress) {
        var newEntry = Map.entry(System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(5), progress);
        BLOCK_BREAK_PROGRESS_MAP.put(Key.of(level, pos), newEntry);

        var clampedProgress = getClampedProgress(progress);
        level.destroyBlockProgress(computeBlockPosHash(pos), pos, clampedProgress);
    }

    public static float getProgress(Level level, BlockPos pos) {
        var entry = BLOCK_BREAK_PROGRESS_MAP.get(Key.of(level, pos));

        return entry == null ? 0.0f : entry.getValue();
    }

    /**
     * Returns the progress at {@code pos} in whichever dimension tracks it.
     *
     * @deprecated use {@link #getProgress(Level, BlockPos)}; progress is kept per dimension.
     */
    @Deprecated
    public static float getProgress(BlockPos pos) {
        var packed = pos.asLong();

        for (var entry : BLOCK_BREAK_PROGRESS_MAP.entrySet()) {
            if (entry.getKey().pos() == packed) {
                return entry.getValue().getValue();
            }
        }

        return 0.0f;
    }

    // Damage progress is a value ranging from 0 to 9 (both ends inclusively).
    // All blocks also have a destruction time (in seconds).
    public static Result damage(Level level, BlockPos blockPos, float damage) {
        // A spot another mod has locked (a fighting arena) takes no damage: these breaks name no breaker, so no
        // break event or level lock would ever see them.
        if (BlockChangeLocks.isLocked(level, blockPos)) {
            return Result.NOT_DAMAGED;
        }

        var immutableBlockPos = blockPos.immutable();

        var entry = BLOCK_BREAK_PROGRESS_MAP.get(Key.of(level, immutableBlockPos));

        var blockState = level.getBlockState(immutableBlockPos);
        var block = blockState.getBlock();
        var currentDestroyProgress = entry == null ? 0 : entry.getValue();
        var defaultDestroyTimeInSeconds = block.defaultDestroyTime();

        if (
            defaultDestroyTimeInSeconds < 0
                || blockState.is(Blocks.FIRE)
                || blockState.is(com.blib.api.common.tag.v1.BLibBlockTags.SHOULD_NOT_BE_DESTROYED)
        ) {
            // This block cannot be destroyed, so abort.
            return Result.NOT_DAMAGED;
        }

        var destroyTimeInTicks = block.defaultDestroyTime() * 20;
        var weight = Math.max(destroyTimeInTicks, 1);

        var newDestroyProgress = currentDestroyProgress + (damage / weight);

        if (newDestroyProgress >= 9) {
            resetProgress(level, immutableBlockPos);
            // A block with a block entity (a chest, a machine) drops itself and what it holds: with no drops, a bullet
            // or
            // a splash of acid deleted the machine and everything inside it. Plain blocks still break without drops.
            level.destroyBlock(immutableBlockPos, blockState.hasBlockEntity());
            return Result.DESTROYED;
        }

        setProgress(level, immutableBlockPos, newDestroyProgress);

        return Result.DAMAGED;
    }

    private static int getClampedProgress(float progress) {
        return (int) Mth.clamp(progress, -1F, 9F);
    }

    private static int computeBlockPosHash(BlockPos pos) {
        return Objects.hash(pos);
    }

    private BlockBreakProgressManager() {
        throw new UnsupportedOperationException();
    }

    public enum Result {
        DAMAGED,
        DESTROYED,
        NOT_DAMAGED
    }
}
