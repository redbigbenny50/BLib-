package com.blib.api.common.spatial.v1.sphere.layer;

import com.blib.api.common.spatial.v1.Vec3Like;

public interface SphereLayer {

    float getMinNormalizedRadius();

    float getMaxNormalizedRadius();

    default boolean contains(LayeredSphere sphere, Vec3Like point) {
        var distSqr = point.distanceSquaredTo(sphere.getCenter());
        var minRadius = sphere.getRadius() * getMinNormalizedRadius();
        var maxRadius = sphere.getRadius() * getMaxNormalizedRadius();

        var minSqr = minRadius * minRadius;
        var maxSqr = maxRadius * maxRadius;

        return distSqr >= minSqr && distSqr < maxSqr;
    }

    default boolean containsFromCenterToOuterEdge(LayeredSphere sphere, Vec3Like pos) {
        var distSqr = pos.distanceSquaredTo(sphere.getCenter());
        var outer = sphere.getRadius() * getMaxNormalizedRadius();
        var outerSqr = outer * outer;

        return distSqr <= outerSqr;
    }

    default double distanceSquaredTo(LayeredSphere sphere, Vec3Like pos, SphereLayerDistanceTarget target) {
        var distToCenterSqr = pos.distanceSquaredTo(sphere.getCenter());
        var radius = sphere.getRadius();

        // Squared distance to a boundary is (d - r)^2, not |d^2 - r^2|, which would rank the inner and outer boundary
        // wrongly for NEAREST_BOUNDARY.
        var distToCenter = Math.sqrt(distToCenterSqr);
        var toInner = distToCenter - radius * getMinNormalizedRadius();
        var toOuter = distToCenter - radius * getMaxNormalizedRadius();

        return switch (target) {
            case INNER_BOUNDARY -> toInner * toInner;
            case OUTER_BOUNDARY -> toOuter * toOuter;
            case NEAREST_BOUNDARY -> Math.min(toInner * toInner, toOuter * toOuter);
        };
    }
}
