package com.blib.internal.mixin.posteffect;

import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.blib.internal.client.posteffect.BLibTerrainMaskFixup;

/**
 * Runs {@link BLibTerrainMaskFixup} after the third {@code renderSectionLayer} call (solid, cutout_mipped, cutout); the
 * call site survives Sodium. {@code require = 0}: if it stops matching, terrain is just unclassified under Sodium
 * instead of crashing.
 */
@Mixin(LevelRenderer.class)
public abstract class MixinLevelRenderer_TerrainMaskFixup {

    @Inject(
        method = "renderLevel",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;renderSectionLayer(Lnet/minecraft/client/renderer/RenderType;DDDLorg/joml/Matrix4f;Lorg/joml/Matrix4f;)V",
            ordinal = 2,
            shift = At.Shift.AFTER
        ),
        require = 0
    )
    private void blib$fixupTerrainMask(CallbackInfo ci) {
        BLibTerrainMaskFixup.run();
    }
}
