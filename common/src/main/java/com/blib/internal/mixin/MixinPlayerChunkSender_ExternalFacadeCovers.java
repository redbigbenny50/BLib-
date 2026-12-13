package com.blib.internal.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.PlayerChunkSender;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.blib.api.common.block.v1.facade.ExternalFacadeCovers;

/**
 * The facade covers on other mods' pipes, and the chunk's claims, follow each chunk a player is sent. Claims go per
 * player here because a chunk that stayed loaded for someone else never loads again for a player who arrives later.
 */
@Mixin(PlayerChunkSender.class)
public abstract class MixinPlayerChunkSender_ExternalFacadeCovers {

    @Inject(method = "sendChunk", at = @At("TAIL"))
    private static void blib$sendCovers(ServerGamePacketListenerImpl connection, ServerLevel level, LevelChunk chunk, CallbackInfo ci) {
        ExternalFacadeCovers.onChunkSent(connection.player, level, chunk);
        com.blib.internal.common.territory.BLibTerritoryManager.INSTANCE.onChunkSent(connection.player, level, chunk.getPos());
    }
}
