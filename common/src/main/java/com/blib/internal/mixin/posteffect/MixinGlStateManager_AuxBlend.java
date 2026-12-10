package com.blib.internal.mixin.posteffect;

import com.mojang.blaze3d.platform.GlStateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.blib.internal.client.posteffect.BLibGbufferUniforms;

/**
 * Keeps blending off for the auxiliary attachments. Vanilla's non-indexed blend enable/func/equation calls apply to
 * every draw buffer and would undo the per-buffer disable from {@code BLibGbufferUniforms} (e.g. the sun blending into
 * the classification byte). Does nothing unless the MRT is attached or the Iris classification pass runs.
 * <p>
 * Only after a blend enable: the blend function and equation calls never change which draw buffers blend, so the
 * re-disable after them was six wasted driver calls each, thousands a frame.
 */
@Mixin(GlStateManager.class)
public abstract class MixinGlStateManager_AuxBlend {

    @Inject(method = "_enableBlend", at = @At("TAIL"), require = 0)
    private static void blib$keepAuxBlendOffAfterEnable(CallbackInfo ci) {
        BLibGbufferUniforms.disableAuxBlending();
    }

}
