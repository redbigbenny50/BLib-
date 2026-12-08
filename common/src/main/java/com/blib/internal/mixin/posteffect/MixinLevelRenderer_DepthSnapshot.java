package com.blib.internal.mixin.posteffect;

import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.blib.internal.client.posteffect.BLibDepthSnapshot;

/**
 * Copies the depth buffer at the end of the level pass, before vanilla clears it for the hand; see
 * {@link BLibDepthSnapshot}. {@code require = 0}: if the target moves, depth-based effects degrade instead of crashing.
 */
@Mixin(LevelRenderer.class)
public abstract class MixinLevelRenderer_DepthSnapshot {

    @Inject(method = "renderLevel", at = @At("TAIL"), require = 0)
    private void blib$captureDepthSnapshot(CallbackInfo ci) {
        BLibDepthSnapshot.capture();
    }
}
