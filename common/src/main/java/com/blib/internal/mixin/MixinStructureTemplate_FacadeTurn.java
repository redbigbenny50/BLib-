package com.blib.internal.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.blib.api.common.block.v1.StructurePlacedBlockEntity;
import com.blib.api.common.block.v1.facade.FacadeBlockEntity;
import com.blib.api.common.block.v1.facade.FacadeCover;
import com.blib.api.common.block.v1.facade.FacadeCoverHolder;

/**
 * Facade looks and pipe covers turn with a rotated or mirrored structure; their states are saved in block entity data,
 * which placeInWorld loads unturned. Then any {@link StructurePlacedBlockEntity} is told it was placed, so its per-face
 * data is turned too. Applies to every template placement (worldgen, jigsaw, /place, structure blocks).
 */
@Mixin(StructureTemplate.class)
public abstract class MixinStructureTemplate_FacadeTurn {

    @WrapOperation(
        method = "placeInWorld",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/entity/BlockEntity;loadWithComponents(Lnet/minecraft/nbt/CompoundTag;Lnet/minecraft/core/HolderLookup$Provider;)V"
        )
    )
    private void blib$turnFacadeLooks(
        BlockEntity blockEntity,
        CompoundTag tag,
        HolderLookup.Provider registries,
        Operation<Void> original,
        @Local(argsOnly = true) StructurePlaceSettings settings
    ) {
        var mirror = settings.getMirror();
        var rotation = settings.getRotation();

        if (blockEntity instanceof FacadeBlockEntity) {
            var state = blockEntity.getBlockState();
            var cornered = state.getBlock() instanceof com.blib.api.common.block.v1.facade.FacadeBlock facadeBlock
                && facadeBlock.geometryShape(state).isCornered();
            tag = FacadeBlockEntity.turnSaved(tag, mirror, rotation, cornered);
        }

        if (blockEntity instanceof FacadeCoverHolder) {
            tag = FacadeCover.turnSaved(tag, mirror, rotation);
        }

        original.call(blockEntity, tag, registries);

        if (blockEntity instanceof StructurePlacedBlockEntity placed) {
            placed.onStructurePlaced(mirror, rotation);
        }
    }
}
