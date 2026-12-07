package com.blib.internal.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Dec 7 - a container screen's panel size, for {@code ScreenFit}. */
@Mixin(AbstractContainerScreen.class)
public interface MixinAbstractContainerScreen_Size {

    @Accessor("imageWidth")
    int blib$imageWidth();

    @Accessor("imageHeight")
    int blib$imageHeight();
}
