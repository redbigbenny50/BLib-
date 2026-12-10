package com.blib.internal.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.blib.api.common.block.v1.facade.ExternalFacadeCovers;

/**
 * A facade cover on another mod's pipe ({@link ExternalFacadeCovers}) adds its shape to outline and collision, blocks
 * light when disguised, and drops with the pipe. These run for every block constantly, so each injection first reads
 * one cached per-state byte saying whether the block is a listed pipe at all.
 */
@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class MixinBlockStateBase_ExternalFacadeCover implements com.blib.internal.facade.ExternalFacadeCoverableState {

    @Shadow
    public abstract Block getBlock();

    @Shadow
    protected abstract BlockState asState();

    /**
     * For one of our own pipes wearing a disguised cover: the same state with no cover, whose light answers are the
     * bare pipe's. Null for every other state. The game keeps one light answer per block state, so a disguised cover is
     * "a wall" whatever its shape; a stair, slab or slope cover - or a glass one - is not, and is answered here ahead
     * of the kept answer (FacadeCover.blocksLight).
     */
    @Unique
    private BlockState blib$bare;

    /**
     * 0 = not worked out yet, 1 = our own disguised cover, 2 = anything else. Volatile: the light, mesh and main
     * threads all ask, and one that reads 1 must also see blib$bare, which is written first.
     */
    @Unique
    private volatile byte blib$ownCover;

    @Unique
    private boolean blib$isOwnOpenCover(BlockGetter level, BlockPos pos) {
        var known = blib$ownCover;

        if (known == 0) {
            var state = asState();

            if (
                com.blib.api.common.block.v1.facade.FacadeCover.state(
                    state
                ) == com.blib.api.common.block.v1.facade.FacadeCover.State.DISGUISED
            ) {
                blib$bare = state.setValue(
                    com.blib.api.common.block.v1.facade.FacadeCover.COVER,
                    com.blib.api.common.block.v1.facade.FacadeCover.State.NONE
                );
                known = 1;
            } else {
                known = 2;
            }

            blib$ownCover = known;
        }

        return known == 1 && !com.blib.api.common.block.v1.facade.FacadeCover.blocksLight(asState(), level, pos);
    }

    /** 0 = not worked out yet, 1 = a coverable pipe, 2 = anything else. */
    @Unique
    private byte blib$coverable;

    @Unique
    private boolean blib$isCoverable() {
        var known = blib$coverable;

        if (known == 0) {
            var block = getBlock();

            // Asked before the block is registered (state caches are built during registration): decide later.
            if (block != Blocks.AIR && BuiltInRegistries.BLOCK.getKey(block).equals(BuiltInRegistries.BLOCK.getDefaultKey())) {
                return false;
            }

            known = ExternalFacadeCovers.isCoverable(block) ? (byte) 1 : (byte) 2;
            blib$coverable = known;
        }

        return known == 1;
    }

    @Override
    public boolean blib$isExternalCoverable() {
        return blib$isCoverable();
    }

    @Inject(
        method = "getShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/shapes/CollisionContext;)Lnet/minecraft/world/phys/shapes/VoxelShape;",
        at = @At("RETURN"),
        cancellable = true
    )
    private void blib$coverShape(BlockGetter level, BlockPos pos, CollisionContext context, CallbackInfoReturnable<VoxelShape> cir) {
        if (blib$isCoverable() && !ExternalFacadeCovers.isAskingRawShape()) {
            cir.setReturnValue(ExternalFacadeCovers.withCover(cir.getReturnValue(), level, pos));
        }
    }

    @Inject(
        method = "getCollisionShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/shapes/VoxelShape;",
        at = @At("RETURN"),
        cancellable = true
    )
    private void blib$coverCollision(BlockGetter level, BlockPos pos, CallbackInfoReturnable<VoxelShape> cir) {
        if (blib$isCoverable()) {
            cir.setReturnValue(ExternalFacadeCovers.withCover(cir.getReturnValue(), level, pos));
        }
    }

    @Inject(
        method = "getCollisionShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/shapes/CollisionContext;)Lnet/minecraft/world/phys/shapes/VoxelShape;",
        at = @At("RETURN"),
        cancellable = true
    )
    private void blib$coverCollisionInContext(
        BlockGetter level,
        BlockPos pos,
        CollisionContext context,
        CallbackInfoReturnable<VoxelShape> cir
    ) {
        if (blib$isCoverable()) {
            cir.setReturnValue(ExternalFacadeCovers.withCover(cir.getReturnValue(), level, pos));
        }
    }

    @Inject(method = "getLightBlock", at = @At("HEAD"), cancellable = true)
    private void blib$coverLight(BlockGetter level, BlockPos pos, CallbackInfoReturnable<Integer> cir) {
        if (blib$isCoverable()) {
            if (ExternalFacadeCovers.blocksLight(level, pos)) {
                cir.setReturnValue(15);
            }
        } else if (blib$isOwnOpenCover(level, pos)) {
            cir.setReturnValue(blib$bare.getLightBlock(level, pos));
        }
    }

    @Inject(method = "propagatesSkylightDown", at = @At("HEAD"), cancellable = true)
    private void blib$coverSkylight(BlockGetter level, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (blib$isCoverable()) {
            if (ExternalFacadeCovers.blocksLight(level, pos)) {
                cir.setReturnValue(false);
            }
        } else if (blib$isOwnOpenCover(level, pos)) {
            cir.setReturnValue(blib$bare.propagatesSkylightDown(level, pos));
        }
    }

    /**
     * The pipe itself is going (broken, blown up, replaced by something else): its cover drops. Several mods swap a
     * pipe for a sibling block as it connects or changes - Oritech's pipe and pipe_connection, Refined Storage's cable
     * colours - so a cover only drops when the new block is not a coverable pipe too.
     */
    @Inject(method = "onRemove", at = @At("HEAD"))
    private void blib$coverDrops(Level level, BlockPos pos, BlockState newState, boolean movedByPiston, CallbackInfo ci) {
        if (
            blib$isCoverable()
                && !level.isClientSide
                && !((com.blib.internal.facade.ExternalFacadeCoverableState) newState).blib$isExternalCoverable()
        ) {
            ExternalFacadeCovers.onPipeRemoved(level, pos);
        }
    }
}
