package com.blib.internal.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.blib.api.client.registry.v1.AzArmorRendererRegistry;
import com.blib.internal.client.animation.cache.AzIdentifiableItemStackAnimatorCache;

/**
 * When the client's world changes (joining, leaving, changing dimension), armour renderers forget their last wearer and
 * the item animators are dropped. Armour renderers live for the whole session and a wearer can be drawn several times
 * per frame, so they cannot let go after each draw the way entity and item renderers do. Item animators keep the last
 * stack they drew, and a stack in an item frame holds the frame and its world. Without this the old world stayed in
 * memory.
 */
@Mixin(Minecraft.class)
public abstract class MixinMinecraft_ReleaseRenderRefs {

    @Inject(method = "updateLevelInEngines", at = @At("HEAD"))
    private void blib$releaseArmorRefs(@Nullable ClientLevel level, CallbackInfo ci) {
        AzArmorRendererRegistry.releaseFrameRefs();
        AzIdentifiableItemStackAnimatorCache.getInstance().clearAnimators();
    }
}
