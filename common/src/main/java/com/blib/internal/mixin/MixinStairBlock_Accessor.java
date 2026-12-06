package com.blib.internal.mixin;

import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Dec 6 - the block a staircase is made from ({@code protected} on {@link StairBlock}), so a facade right-clicked with
 * stairs can take the look of that block: stone stairs give the look of stone. See FacadeBlock.disguiseOf.
 */
@Mixin(StairBlock.class)
public interface MixinStairBlock_Accessor {

    @Accessor("baseState")
    BlockState blib$getBaseState();
}
