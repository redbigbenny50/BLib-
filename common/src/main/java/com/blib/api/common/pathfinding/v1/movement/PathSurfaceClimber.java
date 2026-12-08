package com.blib.api.common.pathfinding.v1.movement;

/**
 * A mob that can climb walls and ceilings along routes planned by BLib's pathfinder; BLib ticks the climb itself.
 * <p>
 * Define a {@code SurfaceClimbState.Sync} with {@code Sync.define(MyMob.class)}, call its {@code defineDefaults} from
 * {@code defineSynchedData}, and return a {@code SurfaceClimbState} from {@code blib$getSurfaceClimbState()}. Routes
 * are planned only when the evaluator has a {@link com.blib.api.common.pathfinding.v1.evaluator.PathSurfaceConfig}.
 * </p>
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
     * Called when the mob lets go of its surface, just before BLib refreshes its box.
     * <p>
     * {@code intoCrawlSpace} is true when it let go because it slipped off a wall into a crawl-height opening: a mob
     * with a crawl should start crawling here, so the box it grows into is the crawl box and not the full standing one.
     * </p>
     *
     * @param intoCrawlSpace whether it let go inside a crawl-height opening
     */
    default void blib$onSurfaceLetGo(boolean intoCrawlSpace) {}

    /**
     * How long this mob may hang on a wall or ceiling with nothing moving it along a route before it lets go, in ticks,
     * asked each tick it holds. A mob with a reason to stay (striking from the ceiling, mid-attack) answers long; one
     * that has run out of route answers short.
     *
     * @return the hold limit in ticks
     */
    default int blib$surfaceHoldLimitTicks() {
        return 600;
    }
}
