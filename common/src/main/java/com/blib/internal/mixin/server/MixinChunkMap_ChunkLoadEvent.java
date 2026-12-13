package com.blib.internal.mixin.server;

import net.minecraft.server.TickTask;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.blib.internal.common.diagnostics.BLibDiagnosticSwitches;
import com.blib.internal.common.event.BLibGlobalEvents;

@Mixin(ChunkMap.class)
public abstract class MixinChunkMap_ChunkLoadEvent {

    @Shadow
    @Final
    ServerLevel level;

    /**
     * Concurrent on purpose: vanilla calls {@code onFullChunkStatusChange} on the server thread, but C2ME moves chunk
     * work onto worker threads, and a plain {@code HashSet} corrupting here would show up as a silent freeze on the
     * chunk path. The set only sees {@code add}/{@code remove}, so the concurrent version costs nothing.
     */
    @Unique
    private final Set<ChunkPos> blib$firedChunks = ConcurrentHashMap.newKeySet();

    /**
     * Runs while the chunk system is mid-update, where touching chunks or tickets can throw
     * {@link java.util.ConcurrentModificationException}. So only cheap checks happen here, and the listeners are queued
     * to run between ticks, skipping chunks gone by then ({@code getChunkNow}). {@code tell} is used, not
     * {@code execute}: on the server thread {@code execute} runs the task right away, inside the chunk work.
     */
    @Inject(at = @At("TAIL"), method = "onFullChunkStatusChange")
    private void blib$onChunkLoad(ChunkPos pos, FullChunkStatus fullChunkStatus, CallbackInfo ci) {
        // Diagnostic kill switch (-Dblib.chunkEvents=false), on by default; see BLibDiagnosticSwitches.
        if (!BLibDiagnosticSwitches.CHUNK_EVENTS_ENABLED) {
            return;
        }

        if (!fullChunkStatus.isOrAfter(FullChunkStatus.FULL)) {
            // Dropping below FULL is the unload edge: forget the chunk so the event fires again on its next load,
            // and so this set stays bounded by the loaded-chunk count.
            blib$firedChunks.remove(pos);
            return;
        }

        if (!blib$firedChunks.add(pos)) {
            return;
        }

        var listeners = BLibGlobalEvents.CHUNK_LOAD.listeners();

        if (listeners.isEmpty()) {
            return;
        }

        var server = level.getServer();
        server.tell(new TickTask(server.getTickCount(), () -> {
            LevelChunk levelChunk = level.getChunkSource().getChunkNow(pos.x, pos.z);

            if (levelChunk == null) {
                return;
            }

            for (var listener : listeners) {
                listener.invoke(level, levelChunk);
            }
        }));
    }
}
