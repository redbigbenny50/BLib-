package com.blib.internal.mixin;

import com.mojang.blaze3d.vertex.SheetedDecalTextureGenerator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Nov 30 - lets AzModelRenderer see the buffer under the block-breaking crack overlay, so a closed one is never written
 * to (the "Not building!" crash from breaking a spawner holding a BLib mob).
 */
@Mixin(SheetedDecalTextureGenerator.class)
public interface SheetedDecalTextureGeneratorAccessor {

    @Accessor("delegate")
    VertexConsumer blib$delegate();
}
