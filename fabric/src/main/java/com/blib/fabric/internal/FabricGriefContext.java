package com.blib.fabric.internal;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;

import com.blib.internal.common.territory.BLibTerritoryManager;

/**
 * The entity the server thread is ticking, innermost first (a passenger ticks inside its vehicle). Server thread only;
 * the client never enters.
 */
public final class FabricGriefContext {

    private static final int MAX_DEPTH = 16;

    private static final Entity[] STACK = new Entity[MAX_DEPTH];

    private static int depth;

    /** Set while the server thread runs, so a read from another thread is never answered from this stack. */
    private static volatile Thread serverThread;

    private FabricGriefContext() {}

    public static void enter(Entity entity) {
        serverThread = Thread.currentThread();

        if (depth < MAX_DEPTH) {
            STACK[depth] = entity;
        }

        depth++;
    }

    public static void leave() {
        if (depth > 0) {
            depth--;

            if (depth < MAX_DEPTH) {
                STACK[depth] = null;
            }
        }
    }

    /** {@return false when the ticking entity stands in a claim that forbids mob griefing} True outside a tick. */
    public static boolean mayGrief() {
        if (depth == 0 || depth > MAX_DEPTH || Thread.currentThread() != serverThread) {
            return true;
        }

        var entity = STACK[depth - 1];

        if (entity == null || !(entity.level() instanceof ServerLevel level)) {
            return true;
        }

        return BLibTerritoryManager.INSTANCE.allowMobGriefingAt(level, new ChunkPos(entity.blockPosition()));
    }
}
