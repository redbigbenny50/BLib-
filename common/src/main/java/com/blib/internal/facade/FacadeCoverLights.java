package com.blib.internal.facade;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

import com.blib.api.common.block.v1.facade.FacadeBlock;
import com.blib.api.common.block.v1.facade.FacadeCover;
import com.blib.api.common.block.v1.facade.FacadeCoverable;

/**
 * Dec 6 - light from covers. [stated] "when a light source block is used on a facade it doesnt illuminate correctly" -
 * on a cable. A facade standing as its own block gives off its disguise's light through its block state; a cover
 * cannot, because the block in that space is the pipe or cable and a block's light is fixed by its state.
 * <p>
 * So the game's block-light engine is asked one more question (MixinBlockLightEngine_FacadeCoverLight): for a covered
 * pipe, the light of the cover's disguise. That question is asked on the lighting thread, which may not touch block
 * entities, so the light of our own pipes' covers is kept here in a small table per level, written on the main thread
 * whenever a cover is loaded, changed or unloaded. Covers on other mods' pipes are already kept in a table that any
 * thread may read (ExternalFacadeCovers.Store), so they are read from there directly.
 * </p>
 * <p>
 * Nothing here runs per tick. The table is read only for a pipe whose state says it wears a disguised cover.
 * </p>
 */
@ApiStatus.Internal
public final class FacadeCoverLights {

    /**
     * One of our own DISGUISED covers: the light it gives off, whether it shuts light out like a wall
     * (FacadeCover.isWall), and the block entity that holds it.
     */
    public record Entry(
        int light,
        boolean wall,
        Object owner
    ) {}

    /** Client only: whether a level is the real client world (not a contraption's or a preview's stand-in). */
    private static volatile Predicate<Level> realClientLevel = level -> false;

    private FacadeCoverLights() {}

    public static void setRealClientLevel(Predicate<Level> test) {
        realClientLevel = test;
    }

    private static boolean isRealLevel(@Nullable Level level) {
        return level instanceof ServerLevel || (level != null && level.isClientSide && realClientLevel.test(level));
    }

    /** The light a cover gives off: its disguise's, as a facade block wearing the same disguise would. */
    public static int lightOf(@Nullable FacadeCover cover) {
        return cover == null || !cover.isPresent() ? 0 : FacadeBlock.lightOfDisguise(cover.getDisguise());
    }

    /**
     * The lighting engine's question: the light of the cover on the pipe {@code state} at {@code packedPos}, or 0. ⚠
     * Called on the lighting thread, and for every block the engine weighs: anything that is not a pipe wearing a
     * disguised cover leaves after a type check or one flag read.
     */
    public static int emission(@Nullable BlockGetter getter, long packedPos, BlockState state) {
        if (state.getBlock() instanceof FacadeCoverable) {
            if (!(getter instanceof Level level) || FacadeCover.state(state) != FacadeCover.State.DISGUISED) {
                return 0;
            }

            var table = ((ExternalFacadeCoverLevel) level).blib$getFacadeCoverLights();
            var entry = table == null ? null : table.get(packedPos);
            return entry == null ? 0 : entry.light();
        }

        if (!((ExternalFacadeCoverableState) state).blib$isExternalCoverable() || !(getter instanceof Level level)) {
            return 0;
        }

        var store = ((ExternalFacadeCoverLevel) level).blib$getExternalFacadeCovers();
        return store == null ? 0 : lightOf(store.get(packedPos));
    }

    /**
     * Whether the disguised cover of one of our own pipes at {@code packedPos} shuts light out like a wall. No level or
     * no note: yes, as a disguised cover always did. ⚠ Lighting thread, and the renderer's mesh threads.
     */
    public static boolean isWall(@Nullable Level level, long packedPos) {
        if (level == null) {
            return true;
        }

        var table = ((ExternalFacadeCoverLevel) level).blib$getFacadeCoverLights();
        var entry = table == null ? null : table.get(packedPos);
        return entry == null || entry.wall();
    }

    /**
     * Whether a disguised cover that is NOT a wall sits in a space saved with no light at all in it - which is how it
     * was saved while every disguised cover counted as a wall. (A space that really is pitch dark reads the same; it is
     * then worked out once more for nothing.) Reads saved light only.
     */
    public static boolean savedAsWall(Level level, BlockPos pos, @Nullable FacadeCover cover) {
        return cover != null
            && cover.getDisguise() != null
            && !cover.isWall()
            && level.getBrightness(LightLayer.BLOCK, pos) == 0
            && level.getBrightness(LightLayer.SKY, pos) == 0;
    }

    /**
     * One of our own covers was changed: note its light and, if that changed, have the light around it worked out
     * again. Main thread, either side.
     */
    public static void changed(@Nullable Level level, BlockPos pos, Object owner, @Nullable FacadeCover cover) {
        note(level, pos, owner, cover, false);
    }

    /**
     * One of our own covers arrived with its chunk. Its light is already in the saved chunk, so nothing is worked out
     * again - unless the saved light is too low, which is a cover from before covers gave light.
     */
    public static void loaded(@Nullable Level level, BlockPos pos, Object owner, @Nullable FacadeCover cover) {
        note(level, pos, owner, cover, true);
    }

    private static void note(@Nullable Level level, BlockPos pos, Object owner, @Nullable FacadeCover cover, boolean loading) {
        if (!isRealLevel(level)) {
            return;
        }

        var light = lightOf(cover);
        // Dec 6 - every DISGUISED cover is noted now, not only one that glows: whether it is a wall to light is read
        // from here too (isWall).
        var disguised = cover != null && cover.isPresent() && cover.getDisguise() != null;
        var wall = disguised && cover.isWall();
        var holder = (ExternalFacadeCoverLevel) level;
        var table = holder.blib$getFacadeCoverLights();

        if (table == null) {
            if (!disguised) {
                return;
            }

            table = holder.blib$makeFacadeCoverLights();
        }

        var key = pos.asLong();
        var old = disguised ? table.put(key, new Entry(light, wall, owner)) : table.remove(key);
        var before = old == null ? 0 : old.light();
        // With no note before, a disguised cover counted as a wall.
        var wallBefore = old == null || old.wall();
        var relight = loading
            ? (light > 0 && level.getBrightness(LightLayer.BLOCK, pos) < light) || savedAsWall(level, pos, cover)
            : before != light || (disguised && wallBefore != wall);

        if (!relight) {
            // nothing changed for the light
        } else if (loading) {
            level.getChunkSource().getLightEngine().checkBlock(pos);
        } else {
            relight(level, pos);
        }

        // The game works out where sky light starts in each column before a chunk's block entities are in, so on every
        // load it takes a disguised cover for a wall. One that is not gets its column put right once the chunk is in.
        if (loading && disguised && !wall && level instanceof ServerLevel server) {
            var at = pos.immutable();
            server.getServer().tell(new net.minecraft.server.TickTask(server.getServer().getTickCount(), () -> {
                if (fixSkyColumn(server, at)) {
                    server.getChunkSource().getLightEngine().checkBlock(at);
                }
            }));
        }
    }

    /**
     * A cover changed how it blocks light without the block changing: do what the game does on a block change - put
     * right where sky light starts in this column, then work the light out again. ⚠ Main thread, loaded chunk only.
     */
    public static void relight(Level level, BlockPos pos) {
        fixSkyColumn(level, pos);
        level.getChunkSource().getLightEngine().checkBlock(pos);
    }

    /** {@return whether the place sky light starts in this column moved} Does nothing if the chunk is not in. */
    public static boolean fixSkyColumn(Level level, BlockPos pos) {
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk != null && chunk.getSkyLightSources().update(chunk, pos.getX() & 15, pos.getY(), pos.getZ() & 15);
    }

    /**
     * A disguised facade BLOCK arrived with its chunk. Before Dec 6 a facade that gives light held that light behind
     * its own full faces, so the chunk was saved dark around it. If it gives light and none of the six spaces round it
     * has any of it, the light is worked out once more. ⚠ Runs while the chunk is still being put together: it may read
     * saved light and the state handed to it, never the world's blocks.
     */
    public static void facadeLoaded(@Nullable Level level, BlockPos pos, BlockState state) {
        if (!(level instanceof ServerLevel) || !state.hasProperty(FacadeBlock.LIGHT)) {
            return;
        }

        var light = state.getValue(FacadeBlock.LIGHT);

        if (light < 2 || light > 15) {
            return;
        }

        for (var side : net.minecraft.core.Direction.values()) {
            if (level.getBrightness(LightLayer.BLOCK, pos.relative(side)) >= light - 1) {
                return;
            }
        }

        level.getChunkSource().getLightEngine().checkBlock(pos);
    }

    /** The block entity holding a cover is gone (broken, or its chunk unloaded): its note goes, if it is still its. */
    public static void forget(@Nullable Level level, BlockPos pos, Object owner) {
        if (level == null) {
            return;
        }

        var table = ((ExternalFacadeCoverLevel) level).blib$getFacadeCoverLights();

        if (table != null && !table.isEmpty()) {
            table.computeIfPresent(pos.asLong(), (key, entry) -> entry.owner() == owner ? null : entry);
        }
    }

    /** A fresh table; one per level, made by the level itself under its lock. */
    public static ConcurrentHashMap<Long, Entry> newTable() {
        return new ConcurrentHashMap<>();
    }
}
