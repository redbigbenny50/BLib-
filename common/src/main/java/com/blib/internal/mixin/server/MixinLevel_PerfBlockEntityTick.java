package com.blib.internal.mixin.server;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.blib.internal.common.perf.BLibPerfProfiler;

/**
 * Times every ticking block entity for {@code /blib perf}, by type. A wrap so it composes with other mods;
 * {@code require = 0} so a mod that rewrites the loop only loses this table.
 */
@Mixin(Level.class)
public abstract class MixinLevel_PerfBlockEntityTick {

    @WrapOperation(
        method = "tickBlockEntities",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/entity/TickingBlockEntity;tick()V"
        ),
        require = 0
    )
    private void blib$perfTimeBlockEntity(TickingBlockEntity ticker, Operation<Void> original) {
        if (!BLibPerfProfiler.isActive() || ((Level) (Object) this).isClientSide()) {
            original.call(ticker);
            return;
        }

        var start = System.nanoTime();

        try {
            original.call(ticker);
        } finally {
            // Other mods' tickers (and wrappers around a removed block entity) can return a null position or name; the
            // profiler must never crash the server, so those are timed under a stand-in instead of throwing.
            var pos = ticker.getPos();
            var type = ticker.getType();
            BLibPerfProfiler.recordBlockEntity(
                type != null ? type : "<unnamed ticker>",
                pos != null ? pos.asLong() : 0L,
                System.nanoTime() - start
            );
        }
    }
}
