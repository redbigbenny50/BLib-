package com.blib.internal.mixin.compat.sable;

import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

import com.blib.api.common.block.v1.facade.ExternalFacadeCovers;

/**
 * Dec 1 - Sable sends its sub-levels' chunks (Create Aeronautics ships) through its own sender, not vanilla's, so the
 * covers on a ship's pipes follow each of those chunks here. Optional: does nothing without Sable.
 */
@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.sublevel.plot.SubLevelPlayerChunkSender", remap = false)
public abstract class MixinSubLevelPlayerChunkSender_ExternalFacadeCover {

    @Inject(method = "sendChunk", at = @At("TAIL"), remap = false)
    private static void blib$sendCovers(
        Consumer<Packet<? super ClientGamePacketListener>> send,
        LevelLightEngine light,
        LevelChunk chunk,
        CallbackInfo ci
    ) {
        if (chunk.getLevel() instanceof ServerLevel level) {
            var payload = ExternalFacadeCovers.payloadForChunk(level, chunk);

            if (payload != null) {
                send.accept(new ClientboundCustomPayloadPacket(payload));
            }
        }
    }
}
