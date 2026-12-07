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
 * Dec 7 - facade looks turn with the structure. [stated] "each of these tanks and tubes should have a monitor and
 * screen facing under it but its like it rotated the wrong way when the structure generated".
 * <p>
 * A structure placed turned or mirrored turns every block state as it places it, then loads each block entity's saved
 * data exactly as saved (verified in the 1.21.1 StructureTemplate.placeInWorld, vanilla and NeoForge alike). A facade
 * keeps its look, and a pipe or cable keeps its cover, as saved block states in that data, so a monitor bank kept the
 * facing it was saved with while the facade around it turned. This hands the block entity a copy with those states
 * turned the same way. Only facades and cover holders are touched; any other block entity loads as before.
 * </p>
 * <p>
 * Then any {@link StructurePlacedBlockEntity} is told the structure placed it, so data kept per face or tied to the
 * world it was built in is put right the same way (pipe ends, cable flanges, breakers, a tank's controller offset).
 * </p>
 * Covers every structure that places through a template: worldgen structures and jigsaw pieces from any mod, /place and
 * structure blocks.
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
            tag = FacadeBlockEntity.turnSaved(tag, mirror, rotation);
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
