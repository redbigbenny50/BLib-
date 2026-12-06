package com.blib.internal.mixin;

import net.minecraft.world.level.lighting.LayerLightSectionStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Dec 6 - whether light is switched on for a section; the game asks this before any block may give off light. */
@Mixin(LayerLightSectionStorage.class)
public interface MixinLayerLightSectionStorage_FacadeCoverLightAccessor {

    @Invoker("lightOnInSection")
    boolean blib$lightOnInSection(long sectionPos);
}
