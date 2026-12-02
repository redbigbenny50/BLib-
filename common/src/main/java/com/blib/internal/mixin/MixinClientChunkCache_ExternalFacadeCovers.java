package com.blib.internal.mixin;

import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.blib.api.common.block.v1.facade.ExternalFacadeCovers;

/**
 * Dec 1 - a chunk the client drops forgets its facade covers on other mods' pipes. They are sent again with the chunk,
 * so one taken off while the player was away never lingers on their screen.
 */
@Mixin(ClientChunkCache.class)
public abstract class MixinClientChunkCache_ExternalFacadeCovers {

    @Shadow
    @Final
    ClientLevel level;

    @Inject(method = "drop", at = @At("HEAD"))
    private void blib$forgetCovers(ChunkPos chunk, CallbackInfo ci) {
        ExternalFacadeCovers.forgetChunk(level, chunk);
    }
}
