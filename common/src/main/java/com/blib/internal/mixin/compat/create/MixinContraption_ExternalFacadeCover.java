package com.blib.internal.mixin.compat.create;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.HashMap;
import java.util.Map;

import com.blib.api.common.block.v1.facade.ExternalFacadeCovers;
import com.blib.api.common.block.v1.facade.FacadeCover;
import com.blib.internal.facade.ExternalFacadeCoverCarrier;
import com.blib.internal.facade.ExternalFacadeCoverableState;
import com.blib.mod.BLib;

/**
 * A covered pipe on a Create contraption keeps its cover: lifted, carried, saved, turned and put back with it. Does
 * nothing without Create; {@code StructureTransform} is reached by name, since BLib doesn't compile against Create.
 */
@Pseudo
@Mixin(targets = "com.simibubi.create.content.contraptions.Contraption", remap = false)
public abstract class MixinContraption_ExternalFacadeCover implements ExternalFacadeCoverCarrier {

    @Unique
    private static final String BLIB_KEY = "BLibFacadeCovers";

    @Shadow
    public BlockPos anchor;

    @Shadow
    protected Map<BlockPos, StructureTemplate.StructureBlockInfo> blocks;

    /** Covers by their position inside the contraption. */
    @Unique
    private final Map<BlockPos, FacadeCover> blib$carried = new HashMap<>();

    @Override
    public Map<BlockPos, FacadeCover> blib$carriedCovers() {
        return blib$carried;
    }

    /** Lifting the blocks out of the world: take each covered pipe's cover first, so its removal drops nothing. */
    @Inject(method = "removeBlocksFromWorld", at = @At("HEAD"), remap = false)
    private void blib$takeCovers(Level level, BlockPos offset, CallbackInfo ci) {
        if (blocks == null || anchor == null) {
            return;
        }

        for (var info : blocks.values()) {
            if (!((ExternalFacadeCoverableState) info.state()).blib$isExternalCoverable()) {
                continue;
            }

            var cover = ExternalFacadeCovers.takeForMove(level, info.pos().offset(anchor).offset(offset));

            if (cover != null) {
                blib$carried.put(info.pos(), cover);
            }
        }
    }

    /** Putting the blocks back: each carried cover lands, turned the way the contraption turned. */
    @Inject(method = "addBlocksToWorld", at = @At("TAIL"), remap = false)
    private void blib$landCovers(Level level, @Coerce Object transform, CallbackInfo ci) {
        if (blib$carried.isEmpty() || level.isClientSide) {
            return;
        }

        for (var entry : Map.copyOf(blib$carried).entrySet()) {
            var cover = entry.getValue();
            var landed = blib$apply(transform, entry.getKey());

            if (landed == null) {
                // Cannot work out where it goes (Create's transform not found): put back where it was taken from, which
                // drops its items there if that spot no longer holds a block it fits. Cleared below, it was lost.
                if (anchor != null) {
                    ExternalFacadeCovers.placeAfterMove(level, entry.getKey().offset(anchor), cover);
                }

                continue;
            }

            var facade = blib$apply(transform, cover.getFacade());
            ExternalFacadeCovers.placeAfterMove(level, landed, ExternalFacadeCovers.turned(cover, facade));
        }

        blib$carried.clear();
    }

    /** Saved with the contraption, and sent to players with it so they can draw the covers while it moves. */
    @Inject(method = "writeNBT", at = @At("RETURN"), remap = false)
    private void blib$saveCovers(HolderLookup.Provider registries, boolean spawnPacket, CallbackInfoReturnable<CompoundTag> cir) {
        if (!blib$carried.isEmpty() && cir.getReturnValue() != null) {
            cir.getReturnValue().put(BLIB_KEY, ExternalFacadeCovers.saveCarried(blib$carried, registries));
        }
    }

    @Inject(method = "readNBT", at = @At("TAIL"), remap = false)
    private void blib$loadCovers(Level level, CompoundTag tag, boolean spawnData, CallbackInfo ci) {
        if (tag.contains(BLIB_KEY, Tag.TAG_LIST)) {
            ExternalFacadeCovers.loadCarried(tag.getList(BLIB_KEY, Tag.TAG_COMPOUND), level.registryAccess(), blib$carried);
        } else {
            blib$carried.clear();
        }
    }

    /** The contraption's own collision world: give it the covers, so a moving covered pipe still collides as one. */
    @Inject(method = "getContraptionWorld", at = @At("RETURN"), remap = false)
    private void blib$coverCollisionWorld(CallbackInfoReturnable<Object> cir) {
        if (!blib$carried.isEmpty() && cir.getReturnValue() instanceof Level world) {
            var store = ExternalFacadeCovers.store(world);

            if (store != null && store.get(blib$carried.keySet().iterator().next()) == null) {
                blib$carried.forEach((pos, cover) -> ExternalFacadeCovers.putVirtual(world, pos, cover));
            }
        }
    }

    // ---- Create's StructureTransform, by name ----

    @Unique
    private static volatile MethodHandle blib$applyPos;

    @Unique
    private static volatile MethodHandle blib$applyState;

    @Unique
    private static BlockPos blib$apply(Object transform, BlockPos pos) {
        try {
            var handle = blib$applyPos;

            if (handle == null) {
                handle = MethodHandles.publicLookup()
                    .findVirtual(transform.getClass(), "apply", MethodType.methodType(BlockPos.class, BlockPos.class));
                blib$applyPos = handle;
            }

            return (BlockPos) handle.invoke(transform, pos);
        } catch (Throwable e) {
            BLib.LOGGER.warn("Facade covers: could not place a cover carried by a Create contraption ({})", e.toString());
            return null;
        }
    }

    @Unique
    private static BlockState blib$apply(Object transform, BlockState state) {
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
