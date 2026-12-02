package com.blib.internal.mixin.compat.sable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;

import com.blib.api.common.block.v1.facade.ExternalFacadeCovers;
import com.blib.api.common.block.v1.facade.FacadeCover;
import com.blib.internal.facade.ExternalFacadeCoverableState;
import com.blib.mod.BLib;

/**
 * [stated] Dec 1 - Create Aeronautics (and anything else on Sable) builds a flying machine by moving its blocks into a
 * Sable sub-level, and back out when it is taken apart. Both go through Sable's moveBlocks, so a covered pipe's cover
 * is taken off before its block moves and landed, turned the same way, where the block arrives. Optional: does nothing
 * without Sable. Sable's AssemblyTransform is reached by name, so BLib does not need Sable to build.
 */
@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.api.SubLevelAssemblyHelper", remap = false)
public abstract class MixinSubLevelAssemblyHelper_ExternalFacadeCover {

    @Unique
    private record Moving(
        BlockPos to,
        FacadeCover cover
    ) {}

    /** Covers lifted at the start of one move, landed at its end (moves run one at a time on the server thread). */
    @Unique
    private static final ThreadLocal<List<Moving>> BLIB_MOVING = ThreadLocal.withInitial(ArrayList::new);

    @Unique
    private static final ThreadLocal<ServerLevel> BLIB_TO = new ThreadLocal<>();

    @Inject(method = "moveBlocks", at = @At("HEAD"), remap = false)
    private static void blib$liftCovers(ServerLevel from, @Coerce Object transform, Iterable<BlockPos> positions, CallbackInfo ci) {
        var moving = BLIB_MOVING.get();
        moving.clear();
        var to = blib$level(transform);
        BLIB_TO.set(to);

        if (to == null) {
            return;
        }

        for (var pos : positions) {
            var state = from.getBlockState(pos);

            if (!((ExternalFacadeCoverableState) state).blib$isExternalCoverable()) {
                continue;
            }

            var cover = ExternalFacadeCovers.takeForMove(from, pos);

            if (cover == null) {
                continue;
            }

            var landing = blib$applyPos(transform, pos.immutable());

            if (landing == null) {
                // Cannot work out where it goes: put it back rather than lose it.
                ExternalFacadeCovers.placeAfterMove(from, pos, cover);
                continue;
            }

            moving.add(new Moving(landing, ExternalFacadeCovers.turned(cover, blib$applyState(transform, cover.getFacade()))));
        }
    }

    @Inject(method = "moveBlocks", at = @At("TAIL"), remap = false)
    private static void blib$landCovers(ServerLevel from, @Coerce Object transform, Iterable<BlockPos> positions, CallbackInfo ci) {
        var to = BLIB_TO.get();
        var moving = BLIB_MOVING.get();

        for (var entry : moving) {
            ExternalFacadeCovers.placeAfterMove(to == null ? from : to, entry.to(), entry.cover());
        }

        moving.clear();
        BLIB_TO.remove();
    }

    // ---- Sable's AssemblyTransform, by name ----

    @Unique
    private static volatile MethodHandle blib$getLevel;

    @Unique
    private static volatile MethodHandle blib$applyPos;

    @Unique
    private static volatile MethodHandle blib$applyState;

    @Unique
    private static ServerLevel blib$level(Object transform) {
        try {
            var handle = blib$getLevel;

            if (handle == null) {
                handle = MethodHandles.publicLookup()
                    .findVirtual(transform.getClass(), "getLevel", MethodType.methodType(ServerLevel.class));
                blib$getLevel = handle;
            }

            return (ServerLevel) handle.invoke(transform);
        } catch (Throwable e) {
            BLib.LOGGER.warn("Facade covers: could not follow a Sable move ({}); covers stay where they were", e.toString());
            return null;
        }
    }

    @Unique
    private static BlockPos blib$applyPos(Object transform, BlockPos pos) {
        try {
            var handle = blib$applyPos;

            if (handle == null) {
                handle = MethodHandles.publicLookup()
                    .findVirtual(transform.getClass(), "apply", MethodType.methodType(BlockPos.class, BlockPos.class));
                blib$applyPos = handle;
            }

            return (BlockPos) handle.invoke(transform, pos);
        } catch (Throwable e) {
            return null;
        }
    }

    @Unique
    private static BlockState blib$applyState(Object transform, BlockState state) {
        try {
            var handle = blib$applyState;

            if (handle == null) {
                handle = MethodHandles.publicLookup()
                    .findVirtual(transform.getClass(), "apply", MethodType.methodType(BlockState.class, BlockState.class));
                blib$applyState = handle;
            }

            return (BlockState) handle.invoke(transform, state);
        } catch (Throwable e) {
            return state;
        }
    }
}
