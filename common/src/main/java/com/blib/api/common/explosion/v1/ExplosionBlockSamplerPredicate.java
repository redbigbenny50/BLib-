package com.blib.api.common.explosion.v1;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;

@FunctionalInterface
public interface ExplosionBlockSamplerPredicate {

    boolean test(Explosion explosion, BlockPos pos);

    /**
     * Distance is tested before the block state, and the order matters for speed.
     * <p>
     * The cursors sweep cubic walls, but an explosion's shape is an ellipsoid, so a large blast offers several times
     * more positions than it will ever destroy (for a 128-block radius, roughly 11.5 million considered against 3
     * million kept). The distance test is pure integer arithmetic, so running it first means the chunk lookup for the
     * block state only happens for positions inside the blast. That lookup never loads a chunk on the spot:
     * {@link ExplosionProcessor} holds the blast's chunks loaded and samples nothing until they all are.
     */
    ExplosionBlockSamplerPredicate DEFAULT = (explosion, pos) -> {
        var centerPos = explosion.config().centerBlockPosition();

        var x = pos.getX() - centerPos.getX();
        var y = pos.getY() - centerPos.getY();
        var z = pos.getZ() - centerPos.getZ();

        if (ExplosionUtil.getNormalizedDistance(explosion, x, y, z) > 1) {
            return false;
        }

        var state = explosion.level().getBlockState(pos);

        // Nothing unbreakable (end portal frames, barriers, command blocks, reinforced deepslate) and nothing tagged as
        // protected; before, only bedrock was spared.
        return !state.isAir()
            && !state.is(Blocks.BEDROCK)
            && state.getBlock().defaultDestroyTime() >= 0
            && !state.is(com.blib.api.common.tag.v1.BLibBlockTags.SHOULD_NOT_BE_DESTROYED);
    };
}
