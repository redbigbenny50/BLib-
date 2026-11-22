package com.blib.api.common.tag.v1;

import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;

import com.blib.mod.BLib;

public class BLibBlockTags {

    public static final TagKey<Block> SHOULD_NOT_BE_DESTROYED = create("should_not_be_destroyed");

    /**
     * Nov 9 - blocks a climbing mob will not grip. Every block with a collision shape is climbable unless it is in this
     * tag, so packs and other mods can opt blocks out. Ships with only the cactus, which hurts whatever holds it.
     */
    public static final TagKey<Block> UNCLIMBABLE = create("pathfinding/unclimbable");

    private static TagKey<Block> create(String path) {
        return BLib.MOD.resources().createTagKey(Registries.BLOCK, path);
    }
}
