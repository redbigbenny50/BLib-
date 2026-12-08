package com.blib.api.common.block.v1.facade;

import net.minecraft.util.StringRepresentable;

/**
 * The facade shapes; all can be placed upside down and two are geometry only ({@link #isGeometryOnly()}). Each is
 * described once in {@link FacadeGeometry} in a standard pose, then rotated by {@code FACING} and flipped by
 * {@code HALF}, so faces, UVs and collision always agree.
 */
public enum FacadeShape implements StringRepresentable {

    BLOCK("block", false, false),
    SLAB("slab", true, false),
    STAIRS("stairs", false, false),
    SLOPE("slope", false, false),
    HALF_SLOPE("half_slope", true, false),
    OUTSIDE_CORNER("outside_corner", false, true),
    HALF_OUTSIDE_CORNER("half_outside_corner", true, true),
    INSIDE_CORNER("inside_corner", false, true),
    HALF_INSIDE_CORNER("half_inside_corner", true, true),
    TRIANGLE("triangle", false, true),
    SLAB_TRIANGLE("slab_triangle", true, true),
    // Vertical half slabs, their outside corner, and the L-shaped inside corner a thin wall needs to turn inward.
    // Full height; each gives 2 per facade, like the slab.
    VERTICAL_SLAB("vertical_slab", false, false, 2),
    VERTICAL_OUTSIDE_CORNER("vertical_outside_corner", false, true, 2),
    VERTICAL_INSIDE_CORNER("vertical_inside_corner", false, true, 2),
    // The two bent forms of STAIRS: the inside corner (the back half plus the front-right quarter stand tall) and the
    // outside corner (only the back-right quarter does). Geometry only, with no block or item of their own: a Stairs
    // facade is drawn and collided as one of them when it turns a corner (see FacadeBlock.STAIRS_SHAPE). Anything
    // that makes one block per shape must skip isGeometryOnly() shapes.
    STAIRS_INNER("stairs_inner", false, false, 1, true),
    STAIRS_OUTER("stairs_outer", false, false, 1, true);

    private final String name;

    private final boolean halfHeight;

    private final boolean cornered;

    private final int yield;

    private final boolean geometryOnly;

    FacadeShape(String name, boolean halfHeight, boolean cornered) {
        this(name, halfHeight, cornered, halfHeight ? 2 : 1);
    }

    FacadeShape(String name, boolean halfHeight, boolean cornered, int yield) {
        this(name, halfHeight, cornered, yield, false);
    }

    FacadeShape(String name, boolean halfHeight, boolean cornered, int yield, boolean geometryOnly) {
        this.name = name;
        this.halfHeight = halfHeight;
        this.cornered = cornered;
        this.yield = yield;
        this.geometryOnly = geometryOnly;
    }

    /**
     * A form another shape takes on by itself (a Stairs facade turning a corner), not a facade anyone can hold or
     * place: it has no block, no item, no recipe and no name. Skip these when registering one block per shape.
     */
    public boolean isGeometryOnly() {
        return geometryOnly;
    }

    @Override
    public String getSerializedName() {
        return name;
    }

    /**
     * Half-height shapes fill at most the lower half of the block (the upper half when placed upside down).
     */
    public boolean isHalfHeight() {
        return halfHeight;
    }

    /**
     * Shapes whose feature sits in one corner (the corners and the triangles). For these a mirror is not a plain facing
     * mirror: the feature moves from the back-right to the back-left, which is the same as turning the facing one step
     * counter-clockwise. Placement also uses this to pick the left or right corner from where you click.
     */
    public boolean isCornered() {
        return cornered;
    }

    /**
     * How many of this shape one facade block gives in the stonecutter: 2 of each half-height shape and each vertical
     * piece, 1 of each other full-height shape. {@link #BLOCK} is the source itself, so it yields 1 (never used as a
     * cutting result).
     */
    public int stonecutterYield() {
        return yield;
    }
}
