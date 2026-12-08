package com.blib.internal.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathFinder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

import com.blib.internal.common.perf.BLibPerfProfiler;

/**
 * Counts and times vanilla path searches for {@code /blib perf} (time, failures, partial paths; vanilla doesn't expose
 * nodes visited). The full descriptor is needed: PathFinder has a private findPath overload.
 */
@Mixin(PathFinder.class)
public abstract class MixinPathFinder_Perf {

    @Unique
    private long blib$perfSearchStartNanos;

    @Inject(
        method = "findPath(Lnet/minecraft/world/level/PathNavigationRegion;Lnet/minecraft/world/entity/Mob;Ljava/util/Set;FIF)Lnet/minecraft/world/level/pathfinder/Path;",
        at = @At("HEAD")
    )
    private void blib$perfFindPathHead(
        PathNavigationRegion region,
        Mob mob,
        Set<BlockPos> targets,
        float maxRange,
        int accuracy,
        float searchDepthMultiplier,
        CallbackInfoReturnable<Path> cir
    ) {
        if (BLibPerfProfiler.isActive()) {
            blib$perfSearchStartNanos = System.nanoTime();
        }
    }

    @Inject(
        method = "findPath(Lnet/minecraft/world/level/PathNavigationRegion;Lnet/minecraft/world/entity/Mob;Ljava/util/Set;FIF)Lnet/minecraft/world/level/pathfinder/Path;",
        at = @At("RETURN")
    )
    private void blib$perfFindPathReturn(
        PathNavigationRegion region,
        Mob mob,
        Set<BlockPos> targets,
        float maxRange,
        int accuracy,
        float searchDepthMultiplier,
        CallbackInfoReturnable<Path> cir
    ) {
        // Never throw from the profiler: another mod may call vanilla's path finder without a mob.
        if (mob == null) {
            blib$perfSearchStartNanos = 0L;
            return;
        }
        if (BLibPerfProfiler.isActive() && blib$perfSearchStartNanos != 0L) {
            var path = cir.getReturnValue();
            BLibPerfProfiler.recordVanillaPathSearch(
                mob,
                System.nanoTime() - blib$perfSearchStartNanos,
                path == null,
                path != null && !path.canReach()
            );
            blib$perfSearchStartNanos = 0L;
        }
    }
}
