package com.blib.internal.mixin;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.blib.mod.client.blood.BloodVignette;

/** Nov 26 - advanced blood: the hurt vignette, drawn first so the hotbar, chat and menus stay on top of it. */
@Mixin(Gui.class)
public abstract class MixinGui_BloodVignette {

    @Inject(method = "render", at = @At("HEAD"), require = 0)
    private void blib$bloodVignette(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        BloodVignette.render(graphics, deltaTracker);
    }
}
