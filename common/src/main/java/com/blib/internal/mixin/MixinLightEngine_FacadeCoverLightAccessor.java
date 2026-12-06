package com.blib.internal.mixin;

import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.lighting.LayerLightSectionStorage;
import net.minecraft.world.level.lighting.LightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Dec 6 - what the block-light hook needs from its parent class: the world it lights and its light storage. */
@Mixin(LightEngine.class)
public interface MixinLightEngine_FacadeCoverLightAccessor {

    @Accessor("chunkSource")
    LightChunkGetter blib$getChunkSource();

    @Accessor("storage")
    LayerLightSectionStorage<?> blib$getStorage();
}
