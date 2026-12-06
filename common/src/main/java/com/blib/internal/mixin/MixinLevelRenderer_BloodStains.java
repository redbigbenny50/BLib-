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
        BloodClient.render(frustumMatrix, projectionMatrix, deltaTracker.getGameTimeDeltaPartialTick(false), false);
    }

    /**
     * Dec 6 - with a shader pack on, stains are drawn through the game's ordinary solid material so the pack lights
     * them, and a pack expects solid things before it shades the world - which it does as the "translucent" section
     * begins. "destroyProgress" is the section after the world's mobs and block entities and before that. Only the
     * shader-pack path draws here; without a pack this does nothing and the hook above draws as it always has.
     * {@code require = 0}: if this point is ever missing, the hook above draws the stains instead.
     */
    @Inject(
        method = "renderLevel",
        at = @At(
            value = "INVOKE_STRING",
            target = "Lnet/minecraft/util/profiling/ProfilerFiller;popPush(Ljava/lang/String;)V",
            args = "ldc=destroyProgress"
        ),
        require = 0
    )
    private void blib$renderBloodStainsEarly(
        DeltaTracker deltaTracker,
        boolean renderBlockOutline,
        Camera camera,
        GameRenderer gameRenderer,
        LightTexture lightTexture,
        Matrix4f frustumMatrix,
        Matrix4f projectionMatrix,
        CallbackInfo ci
    ) {
        BloodClient.render(frustumMatrix, projectionMatrix, deltaTracker.getGameTimeDeltaPartialTick(false), true);
    }
}
