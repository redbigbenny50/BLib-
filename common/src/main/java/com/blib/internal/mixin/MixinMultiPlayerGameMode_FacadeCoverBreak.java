package com.blib.internal.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.blib.api.common.block.v1.facade.FacadeCover;

/**
 * Breaking a covered pipe only takes the cover off, so the client must not guess the pipe is gone. That guess set it
 * to air, which made the pipes around it drop their connection, and the server only sent the pipe back.
 */
@Mixin(MultiPlayerGameMode.class)
public abstract class MixinMultiPlayerGameMode_FacadeCoverBreak {

    @Shadow
    @Final
    private Minecraft minecraft;

    @Inject(method = "destroyBlock", at = @At("HEAD"), cancellable = true)
    private void blib$keepCoveredPipe(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        var level = minecraft.level;

        if (level != null && FacadeCover.state(level, pos, level.getBlockState(pos)) != FacadeCover.State.NONE) {
            cir.setReturnValue(false);
        }
    }
}
