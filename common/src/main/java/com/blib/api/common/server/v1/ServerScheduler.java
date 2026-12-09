package com.blib.api.common.server.v1;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Runs deferred tasks on the server thread, with delays counted in server ticks so pausing does not fire a backlog.
 * <p>
 * Ticked from {@code postLevelTick} for every level on both sides, so {@link #tick(Level)} skips client levels (the
 * render thread must never run server work), drains once per server tick, and runs tasks queued during a drain next
 * time.
 */
public class ServerScheduler {

    private static final long MILLISECONDS_PER_TICK = 50L;

    private static final Queue<ScheduledTask> SCHEDULED_TASKS = new ConcurrentLinkedQueue<>();

    /**
     * The last server tick this scheduler observed. Volatile because {@link #schedule} may be called from a thread
     * other than the one that advances it.
     */
    private static volatile long currentTick = 0L;

    /**
     * The server the queued tasks belong to. When it changes — a world was left and another loaded — the queue is
     * dropped rather than replayed against a server the tasks know nothing about.
     */
    private static MinecraftServer owner = null;

    /**
     * Queues a task to run on the server thread after the given delay.
     * <p>
     * The delay is rounded down to whole server ticks; anything under one tick runs on the next one. Tasks queued
     * before the server has ticked once are discarded when the server starts, so this is for gameplay, not for start-up
     * work.
     */
    public static void schedule(Runnable runnable, Duration duration) {
        var delayInTicks = Math.max(0L, duration.toMillis() / MILLISECONDS_PER_TICK);

        SCHEDULED_TASKS.add(new ScheduledTask(currentTick + delayInTicks, runnable));
    }

    /**
     * Drops every queued task and forgets the server. Called when the server stops, so a left world's server and the
     * entities its tasks captured are not kept in memory.
     */
    public static void clear() {
        SCHEDULED_TASKS.clear();
        owner = null;
        currentTick = 0L;
    }

    public static void tick(Level level) {
        if (level.isClientSide) {
            return;
        }

        var server = level.getServer();

        if (server == null || !server.isSameThread()) {
            return;
        }

        var serverTick = (long) server.getTickCount();

        if (server != owner) {
            owner = server;
            currentTick = serverTick;
            SCHEDULED_TASKS.clear();

            return;
        }

        // postLevelTick fires once per level; only the first call of a given tick should advance time.
        if (serverTick == currentTick) {
            return;
        }

        currentTick = serverTick;

        List<Runnable> dueTasks = null;

        for (var iterator = SCHEDULED_TASKS.iterator(); iterator.hasNext();) {
            var task = iterator.next();

            if (task.dueTick() > serverTick) {
                continue;
            }

            iterator.remove();

            if (dueTasks == null) {
                dueTasks = new ArrayList<>();
            }

            dueTasks.add(task.runnable());
        }

        if (dueTasks == null) {
            return;
        }

        for (var runnable : dueTasks) {
            runnable.run();
        }
    }

    private record ScheduledTask(
        long dueTick,
        Runnable runnable
    ) {}

    private ServerScheduler() {
        throw new UnsupportedOperationException();
    }
}
