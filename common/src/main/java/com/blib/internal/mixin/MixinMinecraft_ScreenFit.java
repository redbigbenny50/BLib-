package com.blib.internal.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.blib.internal.client.screen.ScreenFit;

/**
 * See {@link ScreenFit}: one of our screens that does not fit the window lowers the GUI scale while it is open, and
 * re-fits on resize or GUI Scale change. The screen is laid out again only if the scale changed; on close the player's
 * scale returns. Only the GUI scale changes.
 */
@Mixin(Minecraft.class)
public abstract class MixinMinecraft_ScreenFit {

    @Inject(method = "setScreen", at = @At("RETURN"))
    private void blib$fitScreen(@Nullable Screen screen, CallbackInfo ci) {
        ScreenFit.apply((Minecraft) (Object) this);
    }

    @ModifyArg(
        method = "resizeDisplay",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/Window;setGuiScale(D)V")
    )
    private double blib$fitResize(double scale) {
        var minecraft = (Minecraft) (Object) this;
        return ScreenFit.scaleFor(minecraft.screen, minecraft.getWindow(), scale);
    }
}
