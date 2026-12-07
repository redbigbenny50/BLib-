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
 * Dec 7 - see {@link ScreenFit}: one of our screens that does not fit the window lowers the GUI scale while it is open.
 * <p>
 * On open: after the screen's own setup (its size is known by then), the scale is put right and the screen laid out
 * again only if it changed - a screen that fits is set up once, as always. On close the player's scale comes back. When
 * the window is resized or the GUI Scale option changes with the screen open, the new scale is fitted too. Only the GUI
 * scale changes: the window, the world view and every frame buffer are left alone.
 * </p>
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
