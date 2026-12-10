package com.blib.internal.mixin.posteffect;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.blib.internal.client.posteffect.BLibBlockEntityStage;

/**
 * Marks the window in which a block entity is drawing. See {@link BLibBlockEntityStage}. The per-frame reset lives in
 * {@code MixinLevelRenderer_SkyStage}. {@code require = 0}: if it stops matching, block entities just read as entities.
 */
@Mixin(BlockEntityRenderDispatcher.class)
public abstract class MixinBlockEntityRenderDispatcher_Stage {

    /**
     * Whether HEAD flushed, so RETURN flushes too. The flag is read when a batch is drawn, and vanilla draws block
     * entities into shared buffers it only flushes after the whole block-entity loop, when the flag is already off: so
     * chests, beds, signs, shulkers and banners read as entities. With an effect showing, the buffers are flushed
     * around each block entity so its draws carry the flag; with none, nothing reads it and nothing is flushed. Render
     * thread only.
     */
    @org.spongepowered.asm.mixin.Unique
    private static boolean blib$flushing;

    @Inject(method = "render", at = @At("HEAD"), require = 0)
    private <E extends BlockEntity> void blib$beginBlockEntityStage(
        E blockEntity,
        float partialTick,
        PoseStack poseStack,
        MultiBufferSource bufferSource,
        CallbackInfo ci
    ) {
        blib$flushing = bufferSource instanceof MultiBufferSource.BufferSource
            && com.blib.internal.client.posteffect.BLibPostEffectPipeline.anyEffectActive();

        if (blib$flushing) {
            ((MultiBufferSource.BufferSource) bufferSource).endBatch();
        }

        BLibBlockEntityStage.begin();
    }

    @Inject(method = "render", at = @At("RETURN"), require = 0)
    private <E extends BlockEntity> void blib$endBlockEntityStage(
        E blockEntity,
        float partialTick,
        PoseStack poseStack,
        MultiBufferSource bufferSource,
        CallbackInfo ci
    ) {
        if (blib$flushing && bufferSource instanceof MultiBufferSource.BufferSource source) {
            source.endBatch();
        }

        blib$flushing = false;
        BLibBlockEntityStage.end();
    }
}
