package com.blib.internal.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.HashMap;
import java.util.Map;

import com.blib.api.common.block.v1.facade.ExternalFacadeCovers;
import com.blib.api.common.block.v1.facade.FacadeCover;
import com.blib.internal.facade.ExternalFacadeCoverCarrier;

/**
 * Dec 1 - a piston's moving block carries a covered pipe's cover and lands it when the pipe lands (or drops its items
 * if the pipe never does). Saved with the moving block, so a world closed mid-push keeps it.
 */
@Mixin(PistonMovingBlockEntity.class)
public abstract class MixinPistonMovingBlockEntity_ExternalFacadeCover implements ExternalFacadeCoverCarrier {

    @Unique
    private static final String BLIB_KEY = "BLibFacadeCovers";

    @Unique
    private final Map<BlockPos, FacadeCover> blib$carried = new HashMap<>(1);

    @Override
    public Map<BlockPos, FacadeCover> blib$carriedCovers() {
        return blib$carried;
    }

    @Unique
    private static void blib$land(Level level, BlockPos pos, PistonMovingBlockEntity entity) {
        var carried = ((ExternalFacadeCoverCarrier) entity).blib$carriedCovers();

        if (carried.isEmpty() || level == null || level.getBlockState(pos).is(Blocks.MOVING_PISTON)) {
            return;
        }

        var cover = carried.remove(BlockPos.ZERO);

        if (cover != null) {
            ExternalFacadeCovers.placeAfterMove(level, pos, cover);
        }
    }

    /** The push finished on its own. */
    @Inject(method = "tick", at = @At("RETURN"))
    private static void blib$landAfterTick(Level level, BlockPos pos, BlockState state, PistonMovingBlockEntity entity, CallbackInfo ci) {
        blib$land(level, pos, entity);
    }

    /** The push was cut short (the piston was retracted or updated mid-move). */
    @Inject(method = "finalTick", at = @At("RETURN"))
    private void blib$landAfterFinalTick(CallbackInfo ci) {
        var self = (PistonMovingBlockEntity) (Object) this;
        blib$land(self.getLevel(), self.getBlockPos(), self);
    }

    @Inject(method = "saveAdditional", at = @At("TAIL"))
    private void blib$saveCarried(CompoundTag tag, HolderLookup.Provider registries, CallbackInfo ci) {
        if (!blib$carried.isEmpty()) {
            tag.put(BLIB_KEY, ExternalFacadeCovers.saveCarried(blib$carried, registries));
        }
    }

    @Inject(method = "loadAdditional", at = @At("TAIL"))
    private void blib$loadCarried(CompoundTag tag, HolderLookup.Provider registries, CallbackInfo ci) {
        if (tag.contains(BLIB_KEY, Tag.TAG_LIST)) {
            ExternalFacadeCovers.loadCarried(tag.getList(BLIB_KEY, Tag.TAG_COMPOUND), registries, blib$carried);
        }
    }
}
