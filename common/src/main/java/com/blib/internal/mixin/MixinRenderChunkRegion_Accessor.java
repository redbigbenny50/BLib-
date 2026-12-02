package com.blib.internal.mixin;

import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Dec 1 - the level behind vanilla's chunk-render region, for facade covers on other mods' pipes. */
@Mixin(RenderChunkRegion.class)
public interface MixinRenderChunkRegion_Accessor {

    @Accessor("level")
    Level blib$getLevel();
}
