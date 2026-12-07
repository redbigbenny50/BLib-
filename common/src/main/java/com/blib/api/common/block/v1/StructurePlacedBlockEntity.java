package com.blib.api.common.block.v1;

import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;

/**
 * Dec 7 - a block entity that has to put its saved data right after a structure places it.
 * <p>
 * A structure template turns and mirrors every block STATE it places, but loads each block entity's saved data exactly
 * as it was saved. Data kept per compass face (pipe ends, cable flanges, breakers), offsets to other blocks, or
 * anything tied to the world the structure was built in (the builder as the owner) is wrong once placed.
 * </p>
 * <p>
 * Called once, straight after the saved data is loaded, for every block entity a structure template places that carried
 * saved data: worldgen structures and jigsaw pieces from any mod, /place and structure blocks. Called even when the
 * structure is not turned, so world-tied data can be cleared. The level may be a world-generation region, so touch only
 * this block entity's own data here - neighbours may not be placed yet.
 * </p>
 * The block state is already turned when this runs. Turn a compass face {@code face} with
 * {@code rotation.rotate(mirror.mirror(face))}: the order vanilla uses for the block states.
 */
public interface StructurePlacedBlockEntity {

    void onStructurePlaced(Mirror mirror, Rotation rotation);
}
