package com.blib.internal.mixin.posteffect;

import com.mojang.blaze3d.pipeline.MainTarget;
import com.mojang.blaze3d.pipeline.RenderTarget;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.blib.internal.client.posteffect.BLibIrisCompat;
import com.blib.internal.client.posteffect.BLibMainTargetMRT;

/**
 * Re-allocates the MRT auxiliary attachments when a {@link MainTarget} resizes, and frees them in
 * {@code destroyBuffers} (when they are on the main target) so resizing doesn't leak textures. The
 * {@code instanceof MainTarget} check skips every other render target.
 */
@Mixin(RenderTarget.class)
public abstract class MixinRenderTarget_MRT {

    @Inject(method = "createBuffers", at = @At("TAIL"))
    private void blib$attachAuxOnResize(int width, int height, boolean clearError, CallbackInfo ci) {
        if (BLibIrisCompat.isShaderPackActive()) {
            return;
        }

        var self = (RenderTarget) (Object) this;

        if (self instanceof MainTarget) {
            BLibMainTargetMRT.attach(self.frameBufferId, self.viewWidth, self.viewHeight);
        }
    }

    @Inject(method = "destroyBuffers", at = @At("HEAD"))
    private void blib$destroyAuxOnDestroy(CallbackInfo ci) {
        var self = (RenderTarget) (Object) this;

        // Only free them when they live on the main target. Under a shader pack they belong to the private Iris
        // framebuffer, and a same-size resize (GUI scale change) would otherwise leave it on deleted textures.
        if (self instanceof MainTarget && BLibMainTargetMRT.isAttachedToMainTarget()) {
            BLibMainTargetMRT.destroy();
        }
    }

    @Inject(
        method = "clear",
        at = @At(
            value = "INVOKE",
            target = "Lcom/mojang/blaze3d/platform/GlStateManager;_clear(IZ)V",
            shift = At.Shift.AFTER
        )
    )
    private void blib$clearAuxiliaryAttachments(boolean clearError, CallbackInfo ci) {
        if (BLibIrisCompat.isShaderPackActive()) {
            return;
        }

        var self = (RenderTarget) (Object) this;

        if (self instanceof MainTarget) {
            // Order and binding both matter: glDrawBuffers and glClearBufferfv act on the draw framebuffer, and
            // glClearBufferfv clears the Nth draw buffer, so the mapping must be in place on the right framebuffer
            // first. clearAuxiliaryAttachments binds the MainTarget itself and restores the previous binding.
            BLibMainTargetMRT.clearAuxiliaryAttachments();

            // Then restore the draw-buffer mapping on whatever framebuffer vanilla has bound now, so the rest of the
            // frame sees the state it expects. Cheap; keep it.
            BLibMainTargetMRT.restoreDrawBuffers();
        }
    }
}
