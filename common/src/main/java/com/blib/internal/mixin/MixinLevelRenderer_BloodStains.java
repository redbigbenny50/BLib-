package com.blib.internal.mixin;

import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.blib.mod.client.blood.BloodClient;

/**
 * Nov 26 - advanced blood: draws the stains once the solid world and its entities are down and before translucent
 * terrain, so water and glass in front of a stain still cover it. Hooked on the "translucent" profiler section, which
 * both of renderLevel's paths (Fabulous graphics and the rest) enter, and which Sodium leaves in place.
 * {@code require = 0}: if a future version moves it, stains simply aren't drawn rather than the game failing to load.
 */
@Mixin(LevelRenderer.class)
public abstract class MixinLevelRenderer_BloodStains {

    @Inject(
        method = "renderLevel",
        at = @At(
            value = "INVOKE_STRING",
            target = "Lnet/minecraft/util/profiling/ProfilerFiller;popPush(Ljava/lang/String;)V",
            args = "ldc=translucent"
        ),
        require = 0
    )
    private void blib$renderBloodStains(
        DeltaTracker deltaTracker,
        boolean renderBlockOutline,
        Camera camera,
        GameRenderer gameRenderer,
        LightTexture lightTexture,
        Matrix4f frustumMatrix,
        Matrix4f projectionMatrix,
        CallbackInfo ci
    ) {
        BloodClient.render(frustumMatrix, projectionMatrix, deltaTracker.getGameTimeDeltaPartialTick(false));
    }
}
