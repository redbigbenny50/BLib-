package com.blib.api.common.pathfinding.v1.movement;

/**
 * A mob that can climb walls and ceilings along routes planned by BLib's pathfinder.
 * <p>
 * Nov 9 - implementing this is what turns a planned climb into movement. The pathfinder plans surface routes only for a
 * mob whose evaluator config has a {@link com.blib.api.common.pathfinding.v1.evaluator.PathSurfaceConfig}, and only
 * while its navigator allows climbing ({@code PathNavigator.setSurfaceClimbAllowed}); this interface supplies the
 * per-mob state the movement side keeps while the mob is on a wall. BLib ticks it itself - no call from the entity is
 * needed beyond creating the state and defining its synced data.
 * </p>
 * <p>
 * Typical use, in the entity class:
 * </p>
 *
 * <pre>{@code
 *
 * private static final SurfaceClimbState.Sync CLIMB_SYNC = SurfaceClimbState.Sync.define(MyMob.class);
 *
 * private final SurfaceClimbState climbState = new SurfaceClimbState(this, CLIMB_SYNC);
 *
 * protected void defineSynchedData(SynchedEntityData.Builder builder) {
 *     super.defineSynchedData(builder);
 *     CLIMB_SYNC.defineDefaults(builder);
 * }
 *
 * public SurfaceClimbState blib$getSurfaceClimbState() {
 *     return climbState;
 * }
 * }</pre>
 */
public interface PathSurfaceClimber {

    /**
     * {@return this mob's climbing state} Never null; one instance for the life of the entity.
     */
    SurfaceClimbState blib$getSurfaceClimbState();

    /**
     * {@return whether this mob may climb right now} Checked every tick while it is on a wall and before every grab; a
     * false answer makes it let go. The place for anything that changes during play: a game rule, being captured, a
     * state in which the mob cannot move. Defaults to always.
     */
    default boolean blib$canClimbSurfacesNow() {
        return true;
    }

    /**
     * {@return how fast this mob climbs, as a fraction of how fast it walks} 1 climbs at walking pace. A slow climber
     * should also get a matching higher path cost in its {@code PathSurfaceConfig}, so it walks round more often.
     */
    default double blib$getSurfaceClimbSpeedFactor() {
        return 1.0;
    }

    /**
     * Nov 9 - called when the mob lets go of its surface, just before BLib refreshes its box.
     * <p>
     * {@code intoCrawlSpace} is true when it let go because it has slipped off a wall into a crawl-height opening: a
     * mob with a crawl should start crawling here, so the box it grows into is the crawl box and not the full standing
     * one.
     * </p>
     *
     * @param intoCrawlSpace whether it let go inside a crawl-height opening
     */
    default void blib$onSurfaceLetGo(boolean intoCrawlSpace) {}

    /**
     * Nov 10 - how long this mob may hang on a wall or ceiling with nothing moving it along a route before it lets go,
     * in ticks, asked each tick it holds. A mob with a reason to stay (striking from the ceiling, mid-attack) answers
     * long; one that has simply run out of route answers short, so it does not hang there doing nothing.
     *
     * @return the hold limit in ticks
     */
    default int blib$surfaceHoldLimitTicks() {
        return 600;
    }
}
