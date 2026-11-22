package com.blib.api.common.pathfinding.v1.navigator;

/**
 * Public control and inspection contract for BLib path navigation.
 */
public interface PathNavigatorApi extends PathNavigationCommands, PathNavigationProgressSink {

    /**
     * Returns the read-only state view for this navigator.
     */
    PathNavigationState getState();

    /**
     * Returns the read-only posture decision view for the active path.
     */
    PathNavigationPostureView getPostureView();

    /**
     * Returns the feature/profile control surface for this navigator.
     */
    PathNavigationFeatureControl getFeatureControl();

    /**
     * Returns the runtime tuning and terrain-policy control surface for this navigator.
     */
    PathNavigationRuntimeConfig getRuntimeConfig();

    /**
     * Nov 10 - leaves one cell out of this navigator's searches for a while: a spot the mob tried to move into and
     * could not. Follow it with {@link PathNavigationCommands#requestReplan} for a route that goes round it. Does
     * nothing by default.
     *
     * @param pos   the cell
     * @param ticks for how many navigator ticks
     */
    default void avoidCellFor(net.minecraft.core.BlockPos pos, int ticks) {}

    /**
     * Nov 11 - tells the route how far ABOVE the hold it is heading for this body is hanging, in blocks (0 for none). A
     * body under a ceiling hangs hard up against it, which over a cell with headroom is most of a block above where the
     * route has that cell's hold; without this the hold was never counted as reached from up there.
     *
     * @param lift how far above its hold the body hangs, in blocks
     */
    default void setSurfaceHangLift(double lift) {}
}
