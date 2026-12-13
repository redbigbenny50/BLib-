package com.blib.internal.mixin;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The GOAP debug panel, drawn last so it sits over the rest of the HUD. Draws nothing unless a mob is tracked. */
@Mixin(Gui.class)
public abstract class MixinGui_GoapDebug {

    @Inject(method = "render", at = @At("TAIL"), require = 0)
    private void blib$goapDebugPanel(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        com.blib.mod.client.render.goap.GOAPDebugClient.renderHud(graphics);
    }
}
