package com.blib.internal.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.blib.api.common.block.v1.facade.FacadeCoverHolder;
import com.blib.internal.facade.FacadeCoverLights;

/**
 * Dec 6 - keeps the note of a cover's light ({@link FacadeCoverLights}) in step with the block entity that holds the
 * cover: when it joins a level (its chunk loaded), when its data arrives or changes (a client being told), and when it
 * goes. A disguised facade block joining a level has its light checked once too (FacadeCoverLights.facadeLoaded). Any
 * other block entity pays two type checks.
 */
@Mixin(BlockEntity.class)
public abstract class MixinBlockEntity_FacadeCoverLight {

    @Shadow
    @Nullable
    protected Level level;

    @Shadow
    @Final
    protected BlockPos worldPosition;

    @Inject(method = "setLevel", at = @At("TAIL"))
    private void blib$coverLightJoined(Level joined, CallbackInfo ci) {
        if ((Object) this instanceof FacadeCoverHolder holder) {
            FacadeCoverLights.loaded(joined, worldPosition, this, holder.getFacadeCover());
        } else if ((Object) this instanceof com.blib.api.common.block.v1.facade.FacadeBlockEntity) {
            FacadeCoverLights.facadeLoaded(joined, worldPosition, getBlockState());
        }
    }

    @Shadow
    public abstract net.minecraft.world.level.block.state.BlockState getBlockState();

    @Inject(method = "loadWithComponents", at = @At("TAIL"))
    private void blib$coverLightRead(CompoundTag tag, HolderLookup.Provider registries, CallbackInfo ci) {
        if (level != null && (Object) this instanceof FacadeCoverHolder holder) {
            FacadeCoverLights.changed(level, worldPosition, this, holder.getFacadeCover());
        }
    }

    @Inject(method = "setRemoved", at = @At("TAIL"))
    private void blib$coverLightGone(CallbackInfo ci) {
        if (level != null && (Object) this instanceof FacadeCoverHolder) {
            FacadeCoverLights.forget(level, worldPosition, this);
        }
    }
}
