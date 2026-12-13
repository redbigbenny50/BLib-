package com.blib.api.common.explosion.v1;

import net.minecraft.core.BlockPos;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.Consumer;

public class ExplosionCallbacks {

    public static ExplosionCallbacks.Builder builder() {
        return new ExplosionCallbacks.Builder();
    }

    private @Nullable ExplosionBlockSampler onBlockSampleCallback;

    private @Nullable Consumer<List<BlockPos>> onCycleFinishCallback;

    private @Nullable Runnable onCycleStartCallback;

    private @Nullable Runnable onExplosionFinishCallback;

    private @Nullable Runnable onExplosionStartCallback;

    private ExplosionCallbacks() {}

    public void onBlockSample(Explosion explosion, BlockPos pos) {
        if (onBlockSampleCallback == null) {
            return;
        }

        // A vanilla-style container spills what it held only if the effect actually replaced its block, even when
        // that block does not drop its contents on removal. A container the effect leaves standing keeps its items.
        // Most sampled blocks have no block entity, so the state check skips the block-entity lookup for them.
        var level = explosion.level();
        var before = level.getBlockState(pos);
        net.minecraft.world.Container container = null;

        if (before.hasBlockEntity() && level.getBlockEntity(pos) instanceof net.minecraft.world.Container found) {
            container = found;
        }

        onBlockSampleCallback.sample(explosion, pos);

        // Blocks that drop their contents in onRemove have already emptied the container, so nothing drops twice.
        if (container != null && !level.getBlockState(pos).is(before.getBlock())) {
            net.minecraft.world.Containers.dropContents(level, pos, container);
            container.clearContent();
        }
    }

    public void onCycleFinish(List<BlockPos> sampledBlockPositions) {
        if (onCycleFinishCallback != null) {
            onCycleFinishCallback.accept(sampledBlockPositions);
        }
    }

    public void onCycleStart() {
        if (onCycleStartCallback != null) {
            onCycleStartCallback.run();
        }
    }

    public void onExplosionFinish() {
        if (onExplosionFinishCallback != null) {
            onExplosionFinishCallback.run();
        }
    }

    public void onExplosionStart() {
        if (onExplosionStartCallback != null) {
            onExplosionStartCallback.run();
        }
    }

    public static class Builder {

        private final ExplosionCallbacks callbacks;

        private Builder() {
            callbacks = new ExplosionCallbacks();
        }

        public void withOnBlockSampleCallback(ExplosionBlockSampler sampler) {
            callbacks.onBlockSampleCallback = sampler;
        }

        public void withOnCycleFinishCallback(Consumer<List<BlockPos>> callback) {
            callbacks.onCycleFinishCallback = callback;
        }

        public void withOnCycleStartCallback(Runnable callback) {
            callbacks.onCycleStartCallback = callback;
        }

        public void withOnExplosionFinishCallback(Runnable callback) {
            callbacks.onExplosionFinishCallback = callback;
        }

        public void withOnExplosionStartCallback(Runnable callback) {
            callbacks.onExplosionStartCallback = callback;
        }

        public ExplosionCallbacks build() {
            return callbacks;
        }
    }
}
