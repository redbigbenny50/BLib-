package com.blib.internal.mixin;

import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.BlockLightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.blib.internal.facade.FacadeCoverLights;

/**
 * Dec 6 - a pipe or cable wearing a cover disguised as a light block gives off that block's light. The engine reads a
 * block's light from its state alone; this adds the cover's, which lives beside the block. See
 * {@link FacadeCoverLights}. Runs on the lighting thread.
 */
@Mixin(BlockLightEngine.class)
public abstract class MixinBlockLightEngine_FacadeCoverLight {

    @Inject(method = "getEmission", at = @At("RETURN"), cancellable = true)
    private void blib$coverLight(long packedPos, BlockState state, CallbackInfoReturnable<Integer> cir) {
        var engine = (MixinLightEngine_FacadeCoverLightAccessor) this;
        var cover = FacadeCoverLights.emission(engine.blib$getChunkSource().getLevel(), packedPos, state);

        // The same condition the game puts on a block's own light: only where light is switched on.
        if (
            cover > cir.getReturnValueI()
                && ((MixinLayerLightSectionStorage_FacadeCoverLightAccessor) engine.blib$getStorage()).blib$lightOnInSection(
                    SectionPos.blockToSection(packedPos)
                )
        ) {
            cir.setReturnValue(cover);
        }
    }
}
