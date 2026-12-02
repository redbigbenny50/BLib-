package com.blib.neoforge.internal.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.ChunkRenderTypeSet;
import net.neoforged.neoforge.client.ClientHooks;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.blib.api.common.block.v1.facade.ExternalFacadeCovers;
import com.blib.neoforge.internal.client.facade.NeoForgeFacadeCoveredBakedModel;

/**
 * Dec 1 - NeoForge draws a piston-moved block with EMPTY model data, so a covered pipe in flight would lose its cover
 * on screen. Only while a carried cover is being drawn, and only for our covered-pipe models, the cover's look is added
 * to that data - both for choosing the render layers and for the quads. The pipe's own model is never asked anything
 * new, so other mods' pipes behave exactly as before.
 */
@Mixin(value = ClientHooks.class, remap = false)
public abstract class MixinClientHooks_PistonFacadeCover {

    @WrapOperation(
        method = "renderPistonMovedBlocks",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/resources/model/BakedModel;getRenderTypes(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/util/RandomSource;Lnet/neoforged/neoforge/client/model/data/ModelData;)Lnet/neoforged/neoforge/client/ChunkRenderTypeSet;"
        )
    )
    private static ChunkRenderTypeSet blib$coverLayers(
        BakedModel model,
        BlockState state,
        RandomSource random,
        ModelData data,
        Operation<ChunkRenderTypeSet> original,
        @Local(argsOnly = true) BlockPos pos,
        @Local(argsOnly = true) Level level
    ) {
        return original.call(model, state, random, blib$data(model, state, level, pos, data));
    }

    @WrapOperation(
        method = "renderPistonMovedBlocks",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/block/ModelBlockRenderer;tesselateBlock(Lnet/minecraft/world/level/BlockAndTintGetter;Lnet/minecraft/client/resources/model/BakedModel;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;ZLnet/minecraft/util/RandomSource;JILnet/neoforged/neoforge/client/model/data/ModelData;Lnet/minecraft/client/renderer/RenderType;)V"
        )
    )
    private static void blib$coverData(
        ModelBlockRenderer renderer,
        BlockAndTintGetter level,
        BakedModel model,
        BlockState state,
        BlockPos pos,
        PoseStack poseStack,
        VertexConsumer consumer,
        boolean checkSides,
        RandomSource random,
        long seed,
        int overlay,
        ModelData data,
        RenderType renderType,
        Operation<Void> original
    ) {
        original.call(
            renderer,
            level,
            model,
            state,
            pos,
            poseStack,
            consumer,
            checkSides,
            random,
            seed,
            overlay,
            blib$data(model, state, level, pos, data),
            renderType
        );
    }

    /** Our covered model's data with the carried cover added - only while a carried cover is being drawn. */
    private static ModelData blib$data(BakedModel model, BlockState state, BlockAndTintGetter level, BlockPos pos, ModelData data) {
        var cover = ExternalFacadeCovers.drawingMoved();

        if (cover == null || !(model instanceof NeoForgeFacadeCoveredBakedModel covered)) {
            return data;
        }

        try {
            return covered.withCover(data, cover, state, level, pos);
        } catch (RuntimeException e) {
            return data;
        }
    }
}
