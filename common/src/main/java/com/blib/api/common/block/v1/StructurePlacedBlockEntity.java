package com.blib.api.common.block.v1;

import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;

/**
 * A block entity that fixes its saved data after a structure template places it. Templates rotate block states but load
 * block-entity data as saved, so per-face data, offsets and owners come out wrong. Called once after loading, even when
 * unrotated; the level may be a worldgen region, so touch only this entity's data. Rotate a face with
 * {@code rotation.rotate(mirror.mirror(face))}, as vanilla does for states.
 */
public interface StructurePlacedBlockEntity {

    void onStructurePlaced(Mirror mirror, Rotation rotation);
}
