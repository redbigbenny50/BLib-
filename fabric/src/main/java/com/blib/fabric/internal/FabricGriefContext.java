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

    /**
     * Clears the stack before a level ticks. An entity tick that throws skips its leave(); if another mod catches that
     * exception, the dead entity would otherwise keep answering the griefing rule (and stay in memory) for good.
     */
    public static void reset() {
        if (depth == 0) {
            return;
        }

        java.util.Arrays.fill(STACK, null);
        depth = 0;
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

        if (BLibTerritoryManager.INSTANCE.allowMobGriefingAt(level, new ChunkPos(entity.blockPosition()))) {
            return true;
        }

        // The AVP mods (and BLib) read the raw rule for their own mobs' block breaking, and on NeoForge those reads
        // never reach the mob griefing event, so they ignore claims there. Same here, or on Fabric only every xeno
        // inside any claim (its own hive's included) stopped path-breaking, charging through walls and melting blocks.
        var namespace = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getNamespace();
        return OWN_NAMESPACES.contains(namespace);
    }

    private static final java.util.Set<String> OWN_NAMESPACES = java.util.Set.of("blib", "avp_alien", "avp_human", "avp_predator");
}
