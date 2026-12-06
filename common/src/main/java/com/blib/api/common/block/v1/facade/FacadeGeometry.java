package com.blib.api.common.block.v1.facade;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.List;

/**
 * ⭐ ONE DESCRIPTION OF EVERY FACADE SHAPE, used for both the rendered faces and the collision.
 * <p>
 * <b>The standard pose</b> (block-local units 0..1): facing NORTH, right side up. "Back" is north (z = 0), "front" is
 * south (z = 1), "right" is east (x = 1). Tall sides sit at the back, like vanilla stairs, and corner/triangle features
 * sit at the back-right. {@link #transform} turns that pose to any facing and flips it for {@link Half#TOP}.
 * </p>
 * <p>
 * <b>Collision is stepped.</b> Minecraft collision is boxes only, so slopes and corners are built from a grid of
 * 2-pixel columns, each as tall as the highest point of the real surface above it (so nothing can sink into what you
 * see). A full slope rises 2 pixels per step and a half slope 1 pixel per step: far under any mob's step height, so
 * they walk up them like a gentle staircase. Every shape spans the whole block width and at least half its height, so
 * vanilla's {@code isSolid()} is true for all 11 and BLib's pathfinder treats each one as floor (see the Nov 4 note in
 * {@code UnifiedTerrainEvaluator.hasSupportAtTopUncached}).
 * </p>
 * Results are computed once per shape, facing and half, then cached.
 */
public final class FacadeGeometry {

    /** Collision grid: 8 columns per axis, 2 pixels each. */
    private static final int GRID = 8;

    private static final List<FacadeFace>[] FACE_CACHE = newFaceCache();

    private static final VoxelShape[] SHAPE_CACHE = new VoxelShape[FacadeShape.values().length * 8];

    private static final float[][] OUTLINE_CACHE = new float[FacadeShape.values().length * 8][];

    private FacadeGeometry() {}

    /**
     * How a face's texture is laid out.
     * <ul>
     * <li>{@code AXIS}: a flat face on one of the six block directions, textured like a vanilla face on that side.</li>
     * <li>{@code SLOPE_FRONT}: a slope running down toward the front; the texture runs up the full slope length.</li>
     * <li>{@code SLOPE_LEFT}: a slope running down toward the left (the second facet of a corner piece).</li>
     * </ul>
     * Slopes stretch one whole texture over their length, so neighbouring slope blocks line up seamlessly.
     */
    public enum UvMode {
        AXIS,
        SLOPE_FRONT,
        SLOPE_LEFT
    }

    /**
     * One rendered face in WORLD block-local coordinates (0..1), wound counter-clockwise seen from outside.
     *
     * @param xyz         4 vertices x,y,z, in the corner order vanilla gives that side of a block (see
     *                    {@code inVanillaCornerOrder}); a triangle repeats one corner, next to its twin
     * @param uv          4 texture coordinates u,v in 0..1 of the sprite
     * @param normal      outward unit normal
     * @param shade       nearest block direction, used for vanilla's directional shading
     * @param cull        the side this face lies flush on (hidden when that neighbour covers it), or null
     * @param textureSide which side's texture a disguise uses here: a wall's own side; UP (DOWN upside down) for slopes
     * @param sloped      true for slope and corner facets
     */
    public record FacadeFace(
        float[] xyz,
        float[] uv,
        float[] normal,
        Direction shade,
        Direction cull,
        Direction textureSide,
        boolean sloped
    ) {}

    // -----------------------------------------------------------------------------------------------------------------
    // Public API
    // -----------------------------------------------------------------------------------------------------------------

    public static List<FacadeFace> faces(FacadeShape shape, Direction facing, Half half) {
        var index = cacheIndex(shape, facing, half);
        var cached = FACE_CACHE[index];

        if (cached == null) {
            cached = List.copyOf(buildFaces(shape, facing, half));
            FACE_CACHE[index] = cached;
        }

        return cached;
    }

    /**
     * Nov 7 - [stated] "when you look at them the outline isnt following the edges it has weird step like shapes". The
     * selection outline vanilla draws comes from the block's shape, and a shape is made of boxes - so a slope's is the
     * staircase its collision is built from. This is the shape's REAL edges instead, from the same faces the model is
     * drawn with: diagonal lines along a slope or a triangle.
     * <p>
     * Returned as line segments, six floats each (x1, y1, z1, x2, y2, z2) in block-local coordinates. An edge is kept
     * where two faces meet at an angle or where a face has no neighbour; a seam between two pieces of the same flat
     * surface (the inside corner's two-part floor) is left out, so no line crosses a flat face. Built once per pose.
     * </p>
     */
    public static float[] outlineEdges(FacadeShape shape, Direction facing, Half half) {
        var index = cacheIndex(shape, facing, half);
        var cached = OUTLINE_CACHE[index];

        if (cached == null) {
            cached = buildOutline(faces(shape, facing, half));
            OUTLINE_CACHE[index] = cached;
        }

        return cached;
    }

    private static float[] buildOutline(List<FacadeFace> faces) {
        // Every face edge once (both ends rounded and ordered as the key).
        var ends = new java.util.LinkedHashMap<String, float[]>();

        for (var face : faces) {
            var p = face.xyz();

            for (int corner = 0; corner < 4; corner++) {
                int next = (corner + 1) % 4;
                float ax = p[corner * 3], ay = p[corner * 3 + 1], az = p[corner * 3 + 2];
                float bx = p[next * 3], by = p[next * 3 + 1], bz = p[next * 3 + 2];

                if (Math.abs(ax - bx) + Math.abs(ay - by) + Math.abs(az - bz) < 1.0e-5f) {
                    continue; // a triangle's repeated corner
                }

                var keyA = key(ax, ay, az);
                var keyB = key(bx, by, bz);
                ends.putIfAbsent(keyA.compareTo(keyB) < 0 ? keyA + "|" + keyB : keyB + "|" + keyA, new float[] { ax, ay, az, bx, by, bz });
            }
        }

        // ⚠ A seam can meet a neighbour at a T: one face's long edge alongside two shorter pieces of the next, so the
        // edges never match exactly. So each edge is judged at its MIDPOINT by every face that touches that point: all
        // in one plane is a seam across a flat surface (dropped); faces at an angle make a real edge (kept).
        var lines = new java.util.ArrayList<float[]>();

        for (var edge : ends.values()) {
            float mx = (edge[0] + edge[3]) * 0.5f, my = (edge[1] + edge[4]) * 0.5f, mz = (edge[2] + edge[5]) * 0.5f;
            float[] first = null;
            var crease = false;
            var touching = 0;

            for (var face : faces) {
                if (!touches(face, mx, my, mz)) {
                    continue;
                }

                touching++;
                var n = face.normal();

                if (first == null) {
                    first = n;
                } else if (Math.abs(first[0] - n[0]) + Math.abs(first[1] - n[1]) + Math.abs(first[2] - n[2]) > 1.0e-3f) {
                    crease = true;
                    break;
                }
            }

            if (crease || touching < 2) {
                lines.add(edge);
            }
        }

        var out = new float[lines.size() * 6];

        for (int i = 0; i < lines.size(); i++) {
            System.arraycopy(lines.get(i), 0, out, i * 6, 6);
        }

        return out;
    }

    /** Whether the point lies on this (convex) face, its border included. */
    private static boolean touches(FacadeFace face, float x, float y, float z) {
        var p = face.xyz();
        var n = face.normal();

        if (Math.abs(n[0] * (x - p[0]) + n[1] * (y - p[1]) + n[2] * (z - p[2])) > 1.0e-4f) {
            return false;
        }

        // Inside every edge of the polygon (same side as the normal), with a small tolerance for the border.
        for (int corner = 0; corner < 4; corner++) {
            int next = (corner + 1) % 4;
            float ex = p[next * 3] - p[corner * 3], ey = p[next * 3 + 1] - p[corner * 3 + 1], ez = p[next * 3 + 2] - p[corner * 3 + 2];

            if (Math.abs(ex) + Math.abs(ey) + Math.abs(ez) < 1.0e-5f) {
                continue;
            }

            float vx = x - p[corner * 3], vy = y - p[corner * 3 + 1], vz = z - p[corner * 3 + 2];
            float cx = ey * vz - ez * vy, cy = ez * vx - ex * vz, cz = ex * vy - ey * vx;

            if (cx * n[0] + cy * n[1] + cz * n[2] < -1.0e-4f) {
                return false;
            }
        }

        return true;
    }

    private static String key(float x, float y, float z) {
        return Math.round(x * 4096) + "," + Math.round(y * 4096) + "," + Math.round(z * 4096);
    }

    public static VoxelShape collision(FacadeShape shape, Direction facing, Half half) {
        var index = cacheIndex(shape, facing, half);
        var cached = SHAPE_CACHE[index];

        if (cached == null) {
            cached = buildCollision(shape, facing, half);
            SHAPE_CACHE[index] = cached;
        }

        return cached;
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Height description (standard pose)
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * Height of the top surface over standard-pose point (x, z), or a negative value where the shape has no footprint.
     * Every shape is a height field over the floor: block, slab, stairs, both slopes, both corners and both triangles.
     */
    static double height(FacadeShape shape, double x, double z) {
        var top = shape.isHalfHeight() ? 0.5d : 1.0d;
        var back = z; // distance from the back edge
        var right = 1.0d - x; // distance from the right edge

        return switch (shape) {
            case BLOCK -> 1.0d;
            case SLAB -> 0.5d;
            case STAIRS -> z < 0.5d ? 1.0d : 0.5d;
            // Dec 6 - a staircase turning a corner: the tall step is the back half plus the front-right quarter
            // (inside corner), or only the back-right quarter (outside corner). The rest is the low step.
            case STAIRS_INNER -> z < 0.5d || x >= 0.5d ? 1.0d : 0.5d;
            case STAIRS_OUTER -> z < 0.5d && x >= 0.5d ? 1.0d : 0.5d;
            case SLOPE, HALF_SLOPE -> top * (1.0d - back);
            case OUTSIDE_CORNER, HALF_OUTSIDE_CORNER -> top * (1.0d - Math.max(back, right));
            case INSIDE_CORNER, HALF_INSIDE_CORNER -> top * (1.0d - Math.min(back, right));
            // Right-angle corner at the back-right; the diagonal runs from back-left to front-right.
            case TRIANGLE, SLAB_TRIANGLE -> z <= x ? top : -1.0d;
            // Nov 5 - the vertical pieces: the back half, the back-right quarter, and the back half plus the right
            // half.
            case VERTICAL_SLAB -> z <= 0.5d ? 1.0d : -1.0d;
            case VERTICAL_OUTSIDE_CORNER -> z <= 0.5d && x >= 0.5d ? 1.0d : -1.0d;
            case VERTICAL_INSIDE_CORNER -> z <= 0.5d || x >= 0.5d ? 1.0d : -1.0d;
        };
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Faces (standard pose), then transformed
    // -----------------------------------------------------------------------------------------------------------------

    private static List<FacadeFace> buildFaces(FacadeShape shape, Direction facing, Half half) {
        var polys = new ArrayList<Poly>();
        var t = shape.isHalfHeight() ? 0.5f : 1.0f;

        switch (shape) {
            case BLOCK, SLAB -> box(polys, 0, 0, 0, 1, t, 1);
            case STAIRS -> {
                // Lower slab: bottom, sides and front at half height; its top only where the upper step does not sit.
                quad(polys, 0, -1, 0, UvMode.AXIS, p(0, 0, 0), p(1, 0, 0), p(1, 0, 1), p(0, 0, 1));
                quad(polys, 0, 0, 1, UvMode.AXIS, p(0, 0, 1), p(1, 0, 1), p(1, 0.5f, 1), p(0, 0.5f, 1));
                quad(polys, 0, 1, 0, UvMode.AXIS, p(0, 0.5f, 0.5f), p(1, 0.5f, 0.5f), p(1, 0.5f, 1), p(0, 0.5f, 1));
                // Back: full height in one face.
                quad(polys, 0, 0, -1, UvMode.AXIS, p(0, 0, 0), p(1, 0, 0), p(1, 1, 0), p(0, 1, 0));
                // Upper step: top and riser.
                quad(polys, 0, 1, 0, UvMode.AXIS, p(0, 1, 0), p(1, 1, 0), p(1, 1, 0.5f), p(0, 1, 0.5f));
                quad(polys, 0, 0, 1, UvMode.AXIS, p(0, 0.5f, 0.5f), p(1, 0.5f, 0.5f), p(1, 1, 0.5f), p(0, 1, 0.5f));
                // Sides: lower full-depth strip plus upper back strip.
                for (var x : new float[] { 0, 1 }) {
                    var nx = x == 0 ? -1 : 1;
                    quad(polys, nx, 0, 0, UvMode.AXIS, p(x, 0, 0), p(x, 0, 1), p(x, 0.5f, 1), p(x, 0.5f, 0));
                    quad(polys, nx, 0, 0, UvMode.AXIS, p(x, 0.5f, 0), p(x, 0.5f, 0.5f), p(x, 1, 0.5f), p(x, 1, 0));
                }
            }
            case STAIRS_INNER -> {
                // Dec 6 - the inside corner of a staircase: tall along the back and the right, a low quarter at the
                // front-left. Back and right walls are whole; front and left are a low strip plus the tall part.
                var h = 0.5f;
                quad(polys, 0, -1, 0, UvMode.AXIS, p(0, 0, 0), p(1, 0, 0), p(1, 0, 1), p(0, 0, 1));
                quad(polys, 0, 0, -1, UvMode.AXIS, p(0, 0, 0), p(1, 0, 0), p(1, 1, 0), p(0, 1, 0));
                quad(polys, 1, 0, 0, UvMode.AXIS, p(1, 0, 0), p(1, 0, 1), p(1, 1, 1), p(1, 1, 0));
                quad(polys, 0, 0, 1, UvMode.AXIS, p(0, 0, 1), p(1, 0, 1), p(1, h, 1), p(0, h, 1));
                quad(polys, 0, 0, 1, UvMode.AXIS, p(h, h, 1), p(1, h, 1), p(1, 1, 1), p(h, 1, 1));
                quad(polys, -1, 0, 0, UvMode.AXIS, p(0, 0, 0), p(0, 0, 1), p(0, h, 1), p(0, h, 0));
                quad(polys, -1, 0, 0, UvMode.AXIS, p(0, h, 0), p(0, h, h), p(0, 1, h), p(0, 1, 0));
                // Tall top in two pieces (an L from above), the low step's top, and the two risers down to it.
                quad(polys, 0, 1, 0, UvMode.AXIS, p(0, 1, 0), p(1, 1, 0), p(1, 1, h), p(0, 1, h));
                quad(polys, 0, 1, 0, UvMode.AXIS, p(h, 1, h), p(1, 1, h), p(1, 1, 1), p(h, 1, 1));
                quad(polys, 0, 1, 0, UvMode.AXIS, p(0, h, h), p(h, h, h), p(h, h, 1), p(0, h, 1));
                quad(polys, 0, 0, 1, UvMode.AXIS, p(0, h, h), p(h, h, h), p(h, 1, h), p(0, 1, h));
                quad(polys, -1, 0, 0, UvMode.AXIS, p(h, h, h), p(h, h, 1), p(h, 1, 1), p(h, 1, h));
            }
            case STAIRS_OUTER -> {
                // Dec 6 - the outside corner of a staircase: a low slab with one tall quarter at the back-right.
                var h = 0.5f;
                quad(polys, 0, -1, 0, UvMode.AXIS, p(0, 0, 0), p(1, 0, 0), p(1, 0, 1), p(0, 0, 1));
                quad(polys, 0, 0, 1, UvMode.AXIS, p(0, 0, 1), p(1, 0, 1), p(1, h, 1), p(0, h, 1));
                quad(polys, -1, 0, 0, UvMode.AXIS, p(0, 0, 0), p(0, 0, 1), p(0, h, 1), p(0, h, 0));
                quad(polys, 0, 0, -1, UvMode.AXIS, p(0, 0, 0), p(1, 0, 0), p(1, h, 0), p(0, h, 0));
                quad(polys, 0, 0, -1, UvMode.AXIS, p(h, h, 0), p(1, h, 0), p(1, 1, 0), p(h, 1, 0));
                quad(polys, 1, 0, 0, UvMode.AXIS, p(1, 0, 0), p(1, 0, 1), p(1, h, 1), p(1, h, 0));
                quad(polys, 1, 0, 0, UvMode.AXIS, p(1, h, 0), p(1, h, h), p(1, 1, h), p(1, 1, 0));
                // The low step's top in two pieces (an L from above), the tall quarter's top, and its two risers.
                quad(polys, 0, 1, 0, UvMode.AXIS, p(0, h, 0), p(h, h, 0), p(h, h, 1), p(0, h, 1));
                quad(polys, 0, 1, 0, UvMode.AXIS, p(h, h, h), p(1, h, h), p(1, h, 1), p(h, h, 1));
                quad(polys, 0, 1, 0, UvMode.AXIS, p(h, 1, 0), p(1, 1, 0), p(1, 1, h), p(h, 1, h));
                quad(polys, 0, 0, 1, UvMode.AXIS, p(h, h, h), p(1, h, h), p(1, 1, h), p(h, 1, h));
                quad(polys, -1, 0, 0, UvMode.AXIS, p(h, h, 0), p(h, h, h), p(h, 1, h), p(h, 1, 0));
            }
            case SLOPE, HALF_SLOPE -> {
                quad(polys, 0, -1, 0, UvMode.AXIS, p(0, 0, 0), p(1, 0, 0), p(1, 0, 1), p(0, 0, 1));
                quad(polys, 0, 0, -1, UvMode.AXIS, p(0, 0, 0), p(1, 0, 0), p(1, t, 0), p(0, t, 0));
                quad(polys, 0, 1, t, UvMode.SLOPE_FRONT, p(0, t, 0), p(1, t, 0), p(1, 0, 1), p(0, 0, 1));
                tri(polys, -1, 0, 0, UvMode.AXIS, p(0, 0, 0), p(0, t, 0), p(0, 0, 1));
                tri(polys, 1, 0, 0, UvMode.AXIS, p(1, 0, 0), p(1, t, 0), p(1, 0, 1));
            }
            case OUTSIDE_CORNER, HALF_OUTSIDE_CORNER -> {
                // A pyramid with its peak over the back-right corner.
                var peak = p(1, t, 0);
                quad(polys, 0, -1, 0, UvMode.AXIS, p(0, 0, 0), p(1, 0, 0), p(1, 0, 1), p(0, 0, 1));
                tri(polys, 0, 0, -1, UvMode.AXIS, p(0, 0, 0), p(1, 0, 0), peak);
                tri(polys, 1, 0, 0, UvMode.AXIS, p(1, 0, 0), p(1, 0, 1), peak);
                tri(polys, 0, 1, t, UvMode.SLOPE_FRONT, peak, p(1, 0, 1), p(0, 0, 1));
                tri(polys, -t, 1, 0, UvMode.SLOPE_LEFT, peak, p(0, 0, 1), p(0, 0, 0));
            }
            case INSIDE_CORNER, HALF_INSIDE_CORNER -> {
                // Tall along the back and right edges, dipping to the floor at the front-left corner.
                var low = p(0, 0, 1);
                quad(polys, 0, -1, 0, UvMode.AXIS, p(0, 0, 0), p(1, 0, 0), p(1, 0, 1), p(0, 0, 1));
                quad(polys, 0, 0, -1, UvMode.AXIS, p(0, 0, 0), p(1, 0, 0), p(1, t, 0), p(0, t, 0));
                quad(polys, 1, 0, 0, UvMode.AXIS, p(1, 0, 0), p(1, 0, 1), p(1, t, 1), p(1, t, 0));
                tri(polys, 0, 0, 1, UvMode.AXIS, p(0, 0, 1), p(1, 0, 1), p(1, t, 1));
                tri(polys, -1, 0, 0, UvMode.AXIS, p(0, 0, 0), p(0, t, 0), p(0, 0, 1));
                tri(polys, 0, 1, t, UvMode.SLOPE_FRONT, p(0, t, 0), p(1, t, 0), low);
                tri(polys, -t, 1, 0, UvMode.SLOPE_LEFT, p(1, t, 0), p(1, t, 1), low);
            }
            case TRIANGLE, SLAB_TRIANGLE -> {
                // Prism over the triangle back-left, back-right, front-right.
                tri(polys, 0, -1, 0, UvMode.AXIS, p(0, 0, 0), p(1, 0, 0), p(1, 0, 1));
                tri(polys, 0, 1, 0, UvMode.AXIS, p(0, t, 0), p(1, t, 0), p(1, t, 1));
                quad(polys, 0, 0, -1, UvMode.AXIS, p(0, 0, 0), p(1, 0, 0), p(1, t, 0), p(0, t, 0));
                quad(polys, 1, 0, 0, UvMode.AXIS, p(1, 0, 0), p(1, 0, 1), p(1, t, 1), p(1, t, 0));
                // The diagonal wall faces front-left.
                quad(polys, -1, 0, 1, UvMode.AXIS, p(0, 0, 0), p(1, 0, 1), p(1, t, 1), p(0, t, 0));
            }
            // Nov 5 - vertical pieces, all full height.
            case VERTICAL_SLAB -> box(polys, 0, 0, 0, 1, 1, 0.5f);
            case VERTICAL_OUTSIDE_CORNER -> box(polys, 0.5f, 0, 0, 1, 1, 0.5f);
            case VERTICAL_INSIDE_CORNER -> {
                // The back half and the right half: an L seen from above. Floor and top in two pieces each.
                var h = 0.5f;
                quad(polys, 0, -1, 0, UvMode.AXIS, p(0, 0, 0), p(1, 0, 0), p(1, 0, h), p(0, 0, h));
                quad(polys, 0, -1, 0, UvMode.AXIS, p(h, 0, h), p(1, 0, h), p(1, 0, 1), p(h, 0, 1));
                quad(polys, 0, 1, 0, UvMode.AXIS, p(0, 1, 0), p(1, 1, 0), p(1, 1, h), p(0, 1, h));
                quad(polys, 0, 1, 0, UvMode.AXIS, p(h, 1, h), p(1, 1, h), p(1, 1, 1), p(h, 1, 1));
                // Outer walls: back and right in full, left and front of each leg, and the two inner walls of the L.
                quad(polys, 0, 0, -1, UvMode.AXIS, p(0, 0, 0), p(1, 0, 0), p(1, 1, 0), p(0, 1, 0));
                quad(polys, 1, 0, 0, UvMode.AXIS, p(1, 0, 0), p(1, 0, 1), p(1, 1, 1), p(1, 1, 0));
                quad(polys, -1, 0, 0, UvMode.AXIS, p(0, 0, 0), p(0, 0, h), p(0, 1, h), p(0, 1, 0));
                quad(polys, 0, 0, 1, UvMode.AXIS, p(h, 0, 1), p(1, 0, 1), p(1, 1, 1), p(h, 1, 1));
                quad(polys, 0, 0, 1, UvMode.AXIS, p(0, 0, h), p(h, 0, h), p(h, 1, h), p(0, 1, h));
                quad(polys, -1, 0, 0, UvMode.AXIS, p(h, 0, h), p(h, 0, 1), p(h, 1, 1), p(h, 1, h));
            }
        }

        var faces = new ArrayList<FacadeFace>(polys.size());

        for (var poly : polys) {
            faces.add(transform(poly, facing, half));
        }

        return faces;
    }

    private static void box(List<Poly> polys, float x0, float y0, float z0, float x1, float y1, float z1) {
        quad(polys, 0, -1, 0, UvMode.AXIS, p(x0, y0, z0), p(x1, y0, z0), p(x1, y0, z1), p(x0, y0, z1));
        quad(polys, 0, 1, 0, UvMode.AXIS, p(x0, y1, z0), p(x1, y1, z0), p(x1, y1, z1), p(x0, y1, z1));
        quad(polys, 0, 0, -1, UvMode.AXIS, p(x0, y0, z0), p(x1, y0, z0), p(x1, y1, z0), p(x0, y1, z0));
        quad(polys, 0, 0, 1, UvMode.AXIS, p(x0, y0, z1), p(x1, y0, z1), p(x1, y1, z1), p(x0, y1, z1));
        quad(polys, -1, 0, 0, UvMode.AXIS, p(x0, y0, z0), p(x0, y0, z1), p(x0, y1, z1), p(x0, y1, z0));
        quad(polys, 1, 0, 0, UvMode.AXIS, p(x1, y0, z0), p(x1, y0, z1), p(x1, y1, z1), p(x1, y1, z0));
    }

    private record Poly(
        float[][] points,
        float[] normal,
        UvMode uvMode
    ) {}

    private static float[] p(float x, float y, float z) {
        return new float[] { x, y, z };
    }

    private static void quad(List<Poly> polys, float nx, float ny, float nz, UvMode mode, float[]... points) {
        polys.add(new Poly(points, normalize(nx, ny, nz), mode));
    }

    private static void tri(List<Poly> polys, float nx, float ny, float nz, UvMode mode, float[] a, float[] b, float[] c) {
        polys.add(new Poly(new float[][] { a, b, c }, normalize(nx, ny, nz), mode));
    }

    private static float[] normalize(float x, float y, float z) {
        var length = (float) Math.sqrt(x * x + y * y + z * z);
        return new float[] { x / length, y / length, z / length };
    }

    /**
     * Turns a standard-pose polygon into a world face: texture coordinates for slopes come from the standard pose (so a
     * slope's texture always runs up the slope), the rotation and upside-down flip are applied, flat faces then take
     * vanilla's own layout for whichever side they ended up on, and the winding is fixed to face outward (the flip is a
     * mirror, which reverses it).
     */
    private static FacadeFace transform(Poly poly, Direction facing, Half half) {
        var count = poly.points().length;
        var xyz = new float[12];
        var uv = new float[8];

        for (var i = 0; i < 4; i++) {
            var src = poly.points()[Math.min(i, count - 1)];
            var world = transformPoint(src[0], src[1], src[2], facing, half);
            xyz[i * 3] = world[0];
            xyz[i * 3 + 1] = world[1];
            xyz[i * 3 + 2] = world[2];

            if (poly.uvMode() == UvMode.SLOPE_FRONT) {
                uv[i * 2] = src[0];
                uv[i * 2 + 1] = src[2];
            } else if (poly.uvMode() == UvMode.SLOPE_LEFT) {
                uv[i * 2] = src[2];
                uv[i * 2 + 1] = 1.0f - src[0];
            }
        }

        var n = poly.normal();
        var normal = transformVector(n[0], n[1], n[2], facing, half);
        var shade = nearest(normal);

        if (poly.uvMode() == UvMode.AXIS) {
            for (var i = 0; i < 4; i++) {
                axisUv(shade, xyz[i * 3], xyz[i * 3 + 1], xyz[i * 3 + 2], uv, i);
            }
        }

        if (!windsOutward(xyz, normal)) {
            reverse(xyz, 3);
            reverse(uv, 2);
        }

        inVanillaCornerOrder(xyz, uv, shade);

        // Disguised faces take the disguise's texture for the side they face: walls their own side, slopes and corner
        // facets the top (the bottom when upside down), so a grass slope is grassy and a brick roof shows brick tops.
        var textureSide = shade;

        return new FacadeFace(xyz, uv, normal, shade, flushSide(xyz, normal), textureSide, poly.uvMode() != UvMode.AXIS);
    }

    static float[] transformPoint(float x, float y, float z, Direction facing, Half half) {
        float wx;
        float wz;

        switch (facing) {
            case EAST -> {
                wx = 1.0f - z;
                wz = x;
            }
            case SOUTH -> {
                wx = 1.0f - x;
                wz = 1.0f - z;
            }
            case WEST -> {
                wx = z;
                wz = 1.0f - x;
            }
            default -> {
                wx = x;
                wz = z;
            }
        }

        return new float[] { wx, half == Half.TOP ? 1.0f - y : y, wz };
    }

    private static float[] transformVector(float x, float y, float z, Direction facing, Half half) {
        float wx;
        float wz;

        switch (facing) {
            case EAST -> {
                wx = -z;
                wz = x;
            }
            case SOUTH -> {
                wx = -x;
                wz = -z;
            }
            case WEST -> {
                wx = z;
                wz = -x;
            }
            default -> {
                wx = x;
                wz = z;
            }
        }

        return new float[] { wx, half == Half.TOP ? -y : y, wz };
    }

    /** Vanilla's per-side texture layout (the same one a full-cube JSON element gets). */
    private static void axisUv(Direction side, float x, float y, float z, float[] uv, int i) {
        float u;
        float v;

        switch (side) {
            case DOWN -> {
                u = x;
                v = 1.0f - z;
            }
            case UP -> {
                u = x;
                v = z;
            }
            case NORTH -> {
                u = 1.0f - x;
                v = 1.0f - y;
            }
            case SOUTH -> {
                u = x;
                v = 1.0f - y;
            }
            case WEST -> {
                u = z;
                v = 1.0f - y;
            }
            default -> {
                u = 1.0f - z;
                v = 1.0f - y;
            }
        }

        uv[i * 2] = u;
        uv[i * 2 + 1] = v;
    }

    /** Ties (a 45 degree slope) go to UP/DOWN, so slopes take the brighter top shading. */
    private static Direction nearest(float[] n) {
        var ax = Math.abs(n[0]);
        var ay = Math.abs(n[1]);
        var az = Math.abs(n[2]);

        if (ay >= ax - 1.0e-4f && ay >= az - 1.0e-4f) {
            return n[1] >= 0 ? Direction.UP : Direction.DOWN;
        }

        if (ax >= az) {
            return n[0] >= 0 ? Direction.EAST : Direction.WEST;
        }

        return n[2] >= 0 ? Direction.SOUTH : Direction.NORTH;
    }

    /**
     * The corner order vanilla gives each side of a block: {@code [side][corner]} is that corner's x, y, z as 0 or 1.
     * Copied from vanilla's {@code FaceInfo} (sides in {@code Direction.get3DDataValue()} order: down, up, north,
     * south, west, east). Every order runs counter-clockwise seen from outside.
     */
    private static final float[][][] VANILLA_CORNERS = {
        { { 0, 0, 1 }, { 0, 0, 0 }, { 1, 0, 0 }, { 1, 0, 1 } },
        { { 0, 1, 0 }, { 0, 1, 1 }, { 1, 1, 1 }, { 1, 1, 0 } },
        { { 1, 1, 0 }, { 1, 0, 0 }, { 0, 0, 0 }, { 0, 1, 0 } },
        { { 0, 1, 1 }, { 0, 0, 1 }, { 1, 0, 1 }, { 1, 1, 1 } },
        { { 0, 1, 0 }, { 0, 0, 0 }, { 0, 0, 1 }, { 0, 1, 1 } },
        { { 1, 1, 1 }, { 1, 0, 1 }, { 1, 0, 0 }, { 1, 1, 0 } } };

    /**
     * 🚨 Nov 19 - LISTS A FACE'S CORNERS IN THE ORDER VANILLA LISTS THEM. [tester screenshots] "the facade blocks have
     * shading issues ... the outside is fine its just the ones on the inside of the structure": indoors, a wall of
     * disguised facades showed a hard light step at every block edge - each block bright along one side and dark along
     * the other - beside ordinary blocks that shaded smoothly.
     * <p>
     * Smooth lighting works out one light value for each of a face's four corners and hands them to the face BY CORNER
     * NUMBER: vanilla's block renderer does, and so does Sodium for a face that covers its side of the block (read in
     * both: {@code ModelBlockRenderer.AmbientOcclusionFace}, Sodium's {@code AoNeighborInfo.mapCorners}). Both take it
     * that corner 0 is where vanilla's own block models put it. These faces were listed counter-clockwise, as they must
     * be, but starting from whichever corner the shape was written from - so on most faces every corner wore another
     * corner's light: the gradient across the block ran the wrong way, and met its neighbour's with a jump. (Measured
     * before this: 36 of a full facade block's 48 faces over its 8 placements, 394 of all 512 four-cornered faces.)
     * Outdoors by day the light is the same at every corner, which is why it only showed inside.
     * </p>
     * <p>
     * So the corners are turned round - the same face, the same winding, each corner keeping its texture point - until
     * they sit where vanilla has them. A TRIANGLE has three corners for four numbers: its three are put in their own
     * places and the spare number repeats the corner beside it, so the triangle that is drawn wears the right light.
     * Sloped faces are ordered by where their corners stand seen along {@code side}, which is how the light is handed
     * out for them too.
     * </p>
     *
     * @param xyz  the 4 corners, counter-clockwise seen from outside; reordered in place
     * @param uv   their texture points; reordered with them
     * @param side the side of the block the face is lit as (its nearest direction)
     */
    private static void inVanillaCornerOrder(float[] xyz, float[] uv, Direction side) {
        // The face's own corners, once each, in the order they came (a triangle arrives with one of its three twice).
        var order = new int[4];
        var count = 0;

        for (var i = 0; i < 4; i++) {
            var previous = (i + 3) % 4;

            if (i > 0 && samePoint(xyz, i, previous)) {
                continue;
            }

            order[count++] = i;
        }

        if (count == 4 && samePoint(xyz, 0, 3)) {
            count = 3; // the repeat sat across the end of the list
        }

        if (count < 3) {
            return; // not a face at all; nothing sensible to do
        }

        var corners = VANILLA_CORNERS[side.get3DDataValue()];
        var axis = side.getAxis().ordinal();
        var best = Float.MAX_VALUE;
        var bestSlots = new int[4];
        var slots = new int[4];
        // A quad is tried at each of its 4 turns. A triangle is tried with each of its 3 corners as the one repeated,
        // at each of the 4 turns: 12 ways to fill four numbers from three corners without changing the winding.
        var repeats = count == 4 ? 1 : 3;

        for (var repeated = 0; repeated < repeats; repeated++) {
            var cycle = new int[4];

            if (count == 4) {
                System.arraycopy(order, 0, cycle, 0, 4);
            } else {
                var at = 0;

                for (var i = 0; i < 3; i++) {
                    cycle[at++] = order[i];

                    if (i == repeated) {
                        cycle[at++] = order[i];
                    }
                }
            }

            for (var turn = 0; turn < 4; turn++) {
                var cost = 0.0f;

                for (var slot = 0; slot < 4; slot++) {
                    var vertex = cycle[(slot + turn) % 4];
                    slots[slot] = vertex;

                    for (var k = 0; k < 3; k++) {
                        if (k != axis) {
                            var d = xyz[vertex * 3 + k] - corners[slot][k];
                            cost += d * d;
                        }
                    }
                }

                // Strictly better only: ties keep the first found, so the result never depends on rounding.
                if (cost < best - 1.0e-6f) {
                    best = cost;
                    System.arraycopy(slots, 0, bestSlots, 0, 4);
                }
            }
        }

        var oldXyz = xyz.clone();
        var oldUv = uv.clone();

        for (var slot = 0; slot < 4; slot++) {
            var from = bestSlots[slot];
            System.arraycopy(oldXyz, from * 3, xyz, slot * 3, 3);
            System.arraycopy(oldUv, from * 2, uv, slot * 2, 2);
        }
    }

    private static boolean samePoint(float[] xyz, int a, int b) {
        return Math.abs(xyz[a * 3] - xyz[b * 3]) + Math.abs(xyz[a * 3 + 1] - xyz[b * 3 + 1]) + Math.abs(
            xyz[a * 3 + 2] - xyz[b * 3 + 2]
        ) < 1.0e-5f;
    }

    private static boolean windsOutward(float[] xyz, float[] normal) {
        // Newell's method: robust for quads and for triangles stored with a repeated vertex.
        float nx = 0;
        float ny = 0;
        float nz = 0;

        for (var i = 0; i < 4; i++) {
            var j = (i + 1) % 4;
            var xi = xyz[i * 3];
            var yi = xyz[i * 3 + 1];
            var zi = xyz[i * 3 + 2];
            var xj = xyz[j * 3];
            var yj = xyz[j * 3 + 1];
            var zj = xyz[j * 3 + 2];
            nx += (yi - yj) * (zi + zj);
            ny += (zi - zj) * (xi + xj);
            nz += (xi - xj) * (yi + yj);
        }

        return nx * normal[0] + ny * normal[1] + nz * normal[2] > 0;
    }

    /**
     * Reverses the 4 vertices while keeping a triangle's repeated vertex LAST: vertex 0 stays, then 3, 2, 1. For a
     * triangle (v3 == v2) that gives v0, v2, v2, v1, a valid reversed triangle.
     */
    private static void reverse(float[] data, int stride) {
        for (var k = 0; k < stride; k++) {
            var tmp = data[stride + k];
            data[stride + k] = data[3 * stride + k];
            data[3 * stride + k] = tmp;
        }
    }

    /** The side this face lies flat against, if it lies on the block's outer boundary and faces outward. */
    private static Direction flushSide(float[] xyz, float[] normal) {
        var side = nearest(normal);

        if (Math.abs(normal[side.getAxis().ordinal()]) < 0.999f) {
            return null;
        }

        var axis = side.getAxis().ordinal();
        var boundary = side.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1.0f : 0.0f;

        for (var i = 0; i < 4; i++) {
            if (Math.abs(xyz[i * 3 + axis] - boundary) > 1.0e-5f) {
                return null;
            }
        }

        return side;
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Collision
    // -----------------------------------------------------------------------------------------------------------------

    private static VoxelShape buildCollision(FacadeShape shape, Direction facing, Half half) {
        if (shape == FacadeShape.BLOCK) {
            return Shapes.block();
        }

        var result = Shapes.empty();
        var cell = 1.0d / GRID;

        for (var gx = 0; gx < GRID; gx++) {
            for (var gz = 0; gz < GRID; gz++) {
                var x0 = gx * cell;
                var z0 = gz * cell;
                var x1 = x0 + cell;
                var z1 = z0 + cell;
                var h = cellHeight(shape, x0, z0, x1, z1);

                if (h <= 0.0d) {
                    continue;
                }

                var a = transformPoint((float) x0, 0.0f, (float) z0, facing, half);
                var b = transformPoint((float) x1, (float) h, (float) z1, facing, half);
                var box = Shapes.box(
                    Math.min(a[0], b[0]),
                    Math.min(a[1], b[1]),
                    Math.min(a[2], b[2]),
                    Math.max(a[0], b[0]),
                    Math.max(a[1], b[1]),
                    Math.max(a[2], b[2])
                );
                result = Shapes.joinUnoptimized(result, box, BooleanOp.OR);
            }
        }

        return result.optimize();
    }

    /**
     * The column height over one grid cell: the HIGHEST point of the real surface over that cell, so collision never
     * sits below what you see. Every surface is flat or made of flat pieces whose creases run along the grid's corners,
     * so the highest point is always at one of the cell's four corners. Triangles keep a cell when its centre is inside
     * the footprint, which follows the diagonal to within one pixel.
     */
    private static double cellHeight(FacadeShape shape, double x0, double z0, double x1, double z1) {
        // Footprint shapes: a cell is in when its centre is (exact for the vertical pieces - their edges sit on grid
        // lines).
        if (
            shape == FacadeShape.TRIANGLE || shape == FacadeShape.SLAB_TRIANGLE || shape == FacadeShape.VERTICAL_SLAB
                || shape == FacadeShape.VERTICAL_OUTSIDE_CORNER || shape == FacadeShape.VERTICAL_INSIDE_CORNER
        ) {
            return height(shape, (x0 + x1) * 0.5d, (z0 + z1) * 0.5d);
        }

        if (shape == FacadeShape.STAIRS) {
            // The step edge is at z = 0.5, exactly on a grid line; sample just inside the cell.
            return height(shape, x0, z0 + 1.0e-6d);
        }

        if (shape == FacadeShape.STAIRS_INNER || shape == FacadeShape.STAIRS_OUTER) {
            // Step edges at x = 0.5 and z = 0.5, both on grid lines; sample just inside the cell.
            return height(shape, x0 + 1.0e-6d, z0 + 1.0e-6d);
        }

        var h = height(shape, x0, z0);
        h = Math.max(h, height(shape, x1, z0));
        h = Math.max(h, height(shape, x0, z1));
        h = Math.max(h, height(shape, x1, z1));

        return h;
    }

    // -----------------------------------------------------------------------------------------------------------------

    private static int cacheIndex(FacadeShape shape, Direction facing, Half half) {
        return (shape.ordinal() * 4 + facing.get2DDataValue()) * 2 + (half == Half.TOP ? 1 : 0);
    }

    @SuppressWarnings("unchecked")
    private static List<FacadeFace>[] newFaceCache() {
        return (List<FacadeFace>[]) new List[FacadeShape.values().length * 8];
    }
}
