package com.blib.internal.mixin.posteffect;

import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderBuffers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.blib.internal.client.posteffect.BLibIrisClassificationPass;

/**
 * While the classification pass re-draws entities, "the level's buffer" means the pass's own buffer. Armour libraries
 * (GeckoLib, AzureLib) grab the shared buffer, which would flush with the hand and show armour through walls. Late
 * priority so it runs after a shader mod's hook on the same method.
 */
@Mixin(value = RenderBuffers.class, priority = 1500)
public abstract class MixinRenderBuffers_ClassificationPass {

    @Inject(method = "bufferSource", at = @At("RETURN"), cancellable = true, require = 0)
    private void blib$classificationPassBuffer(CallbackInfoReturnable<MultiBufferSource.BufferSource> cir) {
        var passBufferSource = BLibIrisClassificationPass.activeBufferSource();

        if (passBufferSource != null) {
            cir.setReturnValue(passBufferSource);
        }
    }
}
