package com.blib.internal.mixin.posteffect;

import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderBuffers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.blib.internal.client.posteffect.BLibIrisClassificationPass;

/**
 * Dec 7 - WHILE THE CLASSIFICATION PASS RE-DRAWS ENTITIES, "THE LEVEL'S BUFFER" MEANS THE PASS'S OWN BUFFER.
 * <p>
 * Armour models are handed a vertex consumer and no buffer source, so armour libraries ask the level renderer for its
 * shared one: BLib's own armour model did, GeckoLib's {@code GeoArmorRenderer.renderToBuffer} does (checked in 4.9.4),
 * and AzureLib does the same. During the pass that put the armour's second copy into the shared buffer, where it waited
 * until the first-person hand flushed it: after the depth buffer is cleared and with the hand's field of view. [tester]
 * a player's armour seen through walls, shifted from where he stood, in both vision modes.
 * <p>
 * This answers for every such library at once, including ones not written yet. Outside the pass it changes nothing. The
 * priority is late so this runs after a shader mod's own hook on the same method.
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
