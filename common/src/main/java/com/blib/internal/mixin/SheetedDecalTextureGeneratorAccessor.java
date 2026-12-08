package com.blib.internal.mixin;

import com.mojang.blaze3d.vertex.SheetedDecalTextureGenerator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Lets AzModelRenderer see the buffer under the block-breaking crack overlay, so a closed one is never written to
 * (otherwise breaking a spawner holding a BLib mob crashes with "Not building!").
 */
@Mixin(SheetedDecalTextureGenerator.class)
public interface SheetedDecalTextureGeneratorAccessor {

    @Accessor("delegate")
    VertexConsumer blib$delegate();
}
