package com.blib.neoforge.internal.mixin;

import net.minecraft.client.color.block.BlockColor;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

/**
 * Dec 1 - the colour handlers by block, so a cover on another mod's pipe can add its disguise's tint WITHOUT replacing
 * the pipe's own handler. NeoForge only: NeoForge turns this field into a Map; vanilla (Fabric) keeps an IdMapper, and
 * an accessor of the wrong type would stop the game at startup. Fabric goes through ColorProviderRegistry instead.
 */
@Mixin(BlockColors.class)
public interface MixinBlockColors_Accessor {

    @Accessor("blockColors")
    Map<Block, BlockColor> blib$getBlockColors();
}
